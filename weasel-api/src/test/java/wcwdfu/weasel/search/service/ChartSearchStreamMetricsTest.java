package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.search.service.ChartSearchStreamConnectionRegistry.Lease;

class ChartSearchStreamMetricsTest {

    private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();
    private final ChartSearchQueryService queryService = mock(ChartSearchQueryService.class);
    private final ChartSearchStreamConnectionRegistry connectionRegistry =
        mock(ChartSearchStreamConnectionRegistry.class);
    private final ChartSearchStreamService service = new ChartSearchStreamService(
        queryService,
        mock(ChartSearchRedisEventPublisher.class),
        connectionRegistry,
        meterRegistry,
        60000,
        3000
    );

    @BeforeEach
    void setUp() {
        when(connectionRegistry.acquire(anyLong(), any())).thenAnswer(invocation ->
            new Lease(invocation.getArgument(0), UUID.randomUUID(), UUID.randomUUID()));
        when(connectionRegistry.renew(any())).thenReturn(true);
    }

    @Test
    void countsConnectionsNotUsersAndRemovesEachOnlyOnce() {
        when(queryService.threadOwnerId("subject", 1L)).thenReturn(10L);
        when(queryService.threadSnapshot("subject", 1L))
            .thenReturn(new ChartSearchThreadSnapshot(1L, List.of()));

        service.subscribe("subject", 1L, null);
        service.subscribe("subject", 1L, null);
        assertThat(connections()).isEqualTo(2);

        service.closeForShutdown();
        service.closeForShutdown();

        assertThat(connections()).isZero();
        assertThat(meterRegistry.get("weasel.search.sse.duration").timer().count()).isEqualTo(2);
        verify(connectionRegistry, times(2)).release(any());
    }

    @Test
    void failedSnapshotDoesNotLeakConnectionCount() {
        when(queryService.threadOwnerId("subject", 1L)).thenReturn(10L);
        when(queryService.threadSnapshot("subject", 1L)).thenThrow(new IllegalStateException("snapshot failed"));

        assertThatThrownBy(() -> service.subscribe("subject", 1L, null)).isInstanceOf(IllegalStateException.class);

        assertThat(connections()).isZero();
        assertThat(meterRegistry.get("weasel.search.sse.duration").timer().count()).isEqualTo(1);
        verify(connectionRegistry).release(any());
    }

    private double connections() {
        return meterRegistry.get("weasel.search.sse.connections").gauge().value();
    }
}
