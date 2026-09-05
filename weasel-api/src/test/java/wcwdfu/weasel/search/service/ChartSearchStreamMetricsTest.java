package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

class ChartSearchStreamMetricsTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ChartSearchQueryService queryService = mock(ChartSearchQueryService.class);
    private final ChartSearchStreamService service = new ChartSearchStreamService(
        queryService, mock(ChartSearchRedisEventPublisher.class), registry, 60000, 3000);

    @Test
    void countsConnectionsNotUsersAndRemovesEachOnlyOnce() {
        when(queryService.threadOwnerId("subject", 1L)).thenReturn(10L);
        ChartSearchThreadSnapshot snapshot = mock(ChartSearchThreadSnapshot.class);
        when(snapshot.requests()).thenReturn(List.of());
        when(queryService.threadSnapshot("subject", 1L)).thenReturn(snapshot);
        SseEmitter first = service.subscribe("subject", 1L);
        service.subscribe("subject", 1L);
        assertThat(connections()).isEqualTo(2);
        Map<?, ?> emitters = (Map<?, ?>) ReflectionTestUtils.getField(service, "emitters");
        Object key = emitters.keySet().iterator().next();
        ReflectionTestUtils.invokeMethod(service, "remove", key, first);
        ReflectionTestUtils.invokeMethod(service, "remove", key, first);
        assertThat(connections()).isEqualTo(1);
        assertThat(registry.get("weasel.search.sse.duration").timer().count()).isEqualTo(1);
        service.closeForShutdown();
        assertThat(connections()).isZero();
        assertThat(registry.get("weasel.search.sse.duration").timer().count()).isEqualTo(2);
    }

    @Test
    void failedSnapshotDoesNotLeakConnectionCount() {
        when(queryService.threadOwnerId("subject", 1L)).thenReturn(10L);
        when(queryService.threadSnapshot("subject", 1L)).thenThrow(new IllegalStateException("snapshot failed"));
        assertThatThrownBy(() -> service.subscribe("subject", 1L)).isInstanceOf(IllegalStateException.class);
        assertThat(connections()).isZero();
    }

    private double connections() {
        return registry.get("weasel.search.sse.connections").gauge().value();
    }
}
