package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter.DataWithMediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;
import wcwdfu.weasel.search.service.ChartSearchStreamConnectionRegistry.Lease;

class ChartSearchStreamServiceTest {

    private final ChartSearchQueryService queries = mock(ChartSearchQueryService.class);
    private final ChartSearchRedisEventPublisher publisher = mock(ChartSearchRedisEventPublisher.class);
    private final ChartSearchStreamConnectionRegistry registry = mock(ChartSearchStreamConnectionRegistry.class);
    private final ChartSearchStreamService service = new ChartSearchStreamService(
        queries, publisher, registry, new SimpleMeterRegistry(), 1800000, 3000
    );
    private final Lease lease = new Lease(1L, UUID.randomUUID(), UUID.randomUUID());

    @BeforeEach
    void setUp() {
        when(queries.threadOwnerId("sub", 10L)).thenReturn(1L);
        when(queries.threadSnapshot("sub", 10L)).thenReturn(new ChartSearchThreadSnapshot(1L, List.of()));
        when(registry.acquire(1L, null)).thenReturn(lease);
        when(registry.renew(any())).thenReturn(true);
    }

    @Test
    void allStateEventsKeepTheStableReconnectIdAndShutdownReleasesTheSlot() {
        SseEmitter emitter = service.subscribe("sub", 10L, null);
        service.deliver(1L, 10L, event());
        service.heartbeat();
        service.closeForShutdown();
        service.closeForShutdown();

        assertThat(bufferedText(emitter))
            .contains("event:connected", "event:snapshot", "event:chart-search", "event:server-restarting")
            .contains("retry:3000", "id:" + lease.eventId());
        assertThat(bufferedText(emitter).split("id:" + lease.eventId(), -1)).hasSize(5);
        verify(registry, times(1)).release(lease);
        clearInvocations(registry);
        service.heartbeat();
        service.deliver(1L, 10L, event());
        verify(registry, never()).renew(any());
    }

    @Test
    void initializationFailureReleasesItsLease() {
        when(queries.threadSnapshot("sub", 10L)).thenThrow(new IllegalStateException("DB unavailable"));

        assertThatThrownBy(() -> service.subscribe("sub", 10L, null)).hasMessage("DB unavailable");

        verify(registry).release(lease);
        service.heartbeat();
        verify(registry, never()).renew(any());
    }

    @Test
    void exhaustedQuotaDoesNotLoadSnapshotOrRegisterAnEmitter() {
        when(registry.acquire(1L, null)).thenThrow(new ChatApiException(
            HttpStatus.TOO_MANY_REQUESTS, "ACCOUNT_SSE_CONNECTION_LIMIT_EXCEEDED", "Full", Map.of()
        ));

        assertThatThrownBy(() -> service.subscribe("sub", 10L, null)).isInstanceOf(ChatApiException.class);

        verify(queries, never()).threadSnapshot(any(), any());
        verify(registry, never()).release(any());
    }

    @Test
    void lostLeaseClosesTheConnectionBeforeSendingFurtherEvents() {
        SseEmitter emitter = service.subscribe("sub", 10L, null);
        when(registry.renew(lease)).thenReturn(false);

        service.deliver(1L, 10L, event());
        service.heartbeat();

        assertThat(bufferedText(emitter)).doesNotContain("event:chart-search");
        verify(registry, times(1)).release(lease);
    }

    @Test
    void failedEmitterCleanupDoesNotInterruptDeliveryAndReleasesResourcesOnce() throws IOException {
        Lease failedLease = new Lease(1L, UUID.randomUUID(), UUID.randomUUID());
        Lease healthyLease = new Lease(1L, UUID.randomUUID(), UUID.randomUUID());
        when(registry.acquire(1L, null)).thenReturn(failedLease, healthyLease);
        SseEmitter failedEmitter = mock(SseEmitter.class);
        SseEmitter healthyEmitter = mock(SseEmitter.class);
        AtomicInteger failedSendCount = new AtomicInteger();
        doAnswer(ignored -> {
            if (failedSendCount.incrementAndGet() >= 3) throw new IOException("client disconnected");
            return null;
        }).when(failedEmitter).send(any(SseEmitter.SseEventBuilder.class));
        doThrow(new IllegalStateException("AsyncContext already failed")).when(failedEmitter).complete();
        SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
        AtomicInteger emitterIndex = new AtomicInteger();
        ChartSearchStreamService isolatedService = new ChartSearchStreamService(
            queries, publisher, registry, meterRegistry, 1800000, 3000
        ) {
            @Override
            SseEmitter createEmitter() {
                return emitterIndex.getAndIncrement() == 0 ? failedEmitter : healthyEmitter;
            }
        };
        isolatedService.subscribe("sub", 10L, null);
        isolatedService.subscribe("sub", 10L, null);

        assertThatCode(() -> isolatedService.deliver(1L, 10L, event())).doesNotThrowAnyException();

        verify(failedEmitter, times(3)).send(any(SseEmitter.SseEventBuilder.class));
        verify(healthyEmitter, times(3)).send(any(SseEmitter.SseEventBuilder.class));
        verify(failedEmitter, times(1)).complete();
        verify(registry, times(1)).release(failedLease);
        assertThat(meterRegistry.get("weasel.search.sse.connections").gauge().value()).isEqualTo(1);
        assertThat(meterRegistry.get("weasel.search.sse.duration").timer().count()).isEqualTo(1);

        isolatedService.deliver(1L, 10L, event());
        isolatedService.closeForShutdown();
        isolatedService.closeForShutdown();

        verify(failedEmitter, times(3)).send(any(SseEmitter.SseEventBuilder.class));
        verify(healthyEmitter, times(5)).send(any(SseEmitter.SseEventBuilder.class));
        verify(healthyEmitter, times(1)).complete();
        verify(registry, times(1)).release(healthyLease);
        assertThat(meterRegistry.get("weasel.search.sse.connections").gauge().value()).isZero();
        assertThat(meterRegistry.get("weasel.search.sse.duration").timer().count()).isEqualTo(2);
    }

    @Test
    void reconnectClosesSupersededLocalConnectionWithoutReleasingTheNewOwner() {
        service.subscribe("sub", 10L, null);
        Lease replacement = new Lease(1L, lease.connectionId(), UUID.randomUUID());
        when(registry.acquire(1L, lease.eventId())).thenReturn(replacement);
        when(registry.renew(lease)).thenReturn(false);

        service.subscribe("sub", 10L, lease.eventId());

        verify(registry).release(lease);
        verify(registry, never()).release(replacement);
        service.closeForShutdown();
        verify(registry).release(replacement);
    }

    @Test
    void shutdownRejectsNewSubscriptionsAndLeavesNoLeaseBehind() {
        service.closeForShutdown();

        assertThatThrownBy(() -> service.subscribe("sub", 10L, null))
            .isInstanceOfSatisfying(ChatApiException.class, exception ->
                assertThat(exception.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        verify(registry, never()).acquire(any(), any());
        verify(registry, never()).release(any());
    }

    private ChartSearchStreamEvent event() {
        return new ChartSearchStreamEvent(100L, 10L, 20L, 30L, "RUNNING", "SEARCHING", Map.of(), null);
    }

    @SuppressWarnings("unchecked")
    private String bufferedText(SseEmitter emitter) {
        Set<DataWithMediaType> events = (Set<DataWithMediaType>) ReflectionTestUtils.getField(emitter, "earlySendAttempts");
        return events.stream().map(DataWithMediaType::getData).filter(String.class::isInstance)
            .map(String.class::cast).collect(java.util.stream.Collectors.joining());
    }
}
