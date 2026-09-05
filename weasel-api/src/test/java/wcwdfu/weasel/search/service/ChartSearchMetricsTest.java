package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;

class ChartSearchMetricsTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final ChartSearchMetrics metrics = new ChartSearchMetrics(registry);

    @Test
    void recordsCreationToOutcomeOnlyAfterCommit() {
        ChartSearchRequest request = request(ChartSearchRequestStatus.SUCCEEDED);
        TransactionSynchronizationManager.initSynchronization();
        try {
            metrics.recordOutcomeAfterCommit(request);
            var timer = registry.get("weasel.search.completion").tag("outcome", "SUCCEEDED").timer();
            assertThat(timer.count()).isZero();
            // Capture values at the transition, not a subsequently modified entity.
            when(request.getStatus()).thenReturn(ChartSearchRequestStatus.FAILED);
            TransactionSynchronizationManager.getSynchronizations().forEach(TransactionSynchronization::afterCommit);
            assertThat(timer.count()).isEqualTo(1);
            assertThat(timer.totalTime(TimeUnit.SECONDS)).isEqualTo(12);
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void rollbackAndRunningProgressDoNotCountAsOutcomes() {
        metrics.recordOutcomeAfterCommit(request(ChartSearchRequestStatus.RUNNING));
        TransactionSynchronizationManager.initSynchronization();
        try {
            metrics.recordOutcomeAfterCommit(request(ChartSearchRequestStatus.FAILED));
            TransactionSynchronizationManager.getSynchronizations().forEach(
                callback -> callback.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
            assertThat(registry.get("weasel.search.completion").timers()).allSatisfy(
                timer -> assertThat(timer.count()).isZero());
        } finally {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void needsInputIsItsOwnOutcomeWithoutCompletedTimestamp() {
        ChartSearchRequest request = request(ChartSearchRequestStatus.NEEDS_INPUT);
        when(request.getCompletedAt()).thenReturn(null);
        when(request.getCreatedAt()).thenReturn(Instant.now().minusSeconds(2));
        metrics.recordOutcomeAfterCommit(request);
        var timer = registry.get("weasel.search.completion").tag("outcome", "NEEDS_INPUT").timer();
        assertThat(timer.count()).isEqualTo(1);
        assertThat(timer.totalTime(TimeUnit.SECONDS)).isGreaterThanOrEqualTo(2);
    }

    private ChartSearchRequest request(ChartSearchRequestStatus status) {
        ChartSearchRequest request = mock(ChartSearchRequest.class);
        when(request.getStatus()).thenReturn(status);
        when(request.getCreatedAt()).thenReturn(Instant.parse("2026-01-01T00:00:00Z"));
        when(request.getCompletedAt()).thenReturn(Instant.parse("2026-01-01T00:00:12Z"));
        return request;
    }
}
