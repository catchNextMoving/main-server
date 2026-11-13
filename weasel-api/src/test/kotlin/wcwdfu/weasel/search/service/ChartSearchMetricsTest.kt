package wcwdfu.weasel.search.service

import io.micrometer.core.instrument.Timer
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import java.time.Instant
import java.util.concurrent.TimeUnit
import java.util.function.Consumer

class ChartSearchMetricsTest {
    private val registry = SimpleMeterRegistry()
    private val metrics = ChartSearchMetrics(registry)

    @Test
    fun recordsCreationToOutcomeOnlyAfterCommit() {
        val request = request(ChartSearchRequestStatus.SUCCEEDED)
        TransactionSynchronizationManager.initSynchronization()
        try {
            metrics.recordOutcomeAfterCommit(request)
            val timer = registry.get("weasel.search.completion").tag("outcome", "SUCCEEDED").timer()
            Assertions.assertThat(timer.count()).isZero()
            // Capture values at the transition, not a subsequently modified entity.
            org.mockito.kotlin.whenever(request.status).thenReturn(ChartSearchRequestStatus.FAILED)
            TransactionSynchronizationManager.getSynchronizations()
                .forEach({ obj: TransactionSynchronization -> obj.afterCommit() })
            Assertions.assertThat(timer.count()).isEqualTo(1)
            Assertions.assertThat(timer.totalTime(TimeUnit.SECONDS)).isEqualTo(12.0)
        } finally {
            TransactionSynchronizationManager.clearSynchronization()
        }
    }

    @Test
    fun rollbackAndRunningProgressDoNotCountAsOutcomes() {
        metrics.recordOutcomeAfterCommit(request(ChartSearchRequestStatus.RUNNING))
        TransactionSynchronizationManager.initSynchronization()
        try {
            metrics.recordOutcomeAfterCommit(request(ChartSearchRequestStatus.FAILED))
            TransactionSynchronizationManager.getSynchronizations().forEach(
                Consumer { callback: TransactionSynchronization ->
                    callback.afterCompletion(
                        TransactionSynchronization.STATUS_ROLLED_BACK
                    )
                })
            Assertions.assertThat<Timer?>(registry.get("weasel.search.completion").timers()).allSatisfy(
                ThrowingConsumer { timer: Timer -> Assertions.assertThat(timer.count()).isZero() })
        } finally {
            TransactionSynchronizationManager.clearSynchronization()
        }
    }

    @Test
    fun needsInputIsItsOwnOutcomeWithoutCompletedTimestamp() {
        val request = request(ChartSearchRequestStatus.NEEDS_INPUT)
        org.mockito.kotlin.whenever(request.completedAt).thenReturn(null)
        org.mockito.kotlin.whenever(request.createdAt).thenReturn(Instant.now().minusSeconds(2))
        metrics.recordOutcomeAfterCommit(request)
        val timer = registry.get("weasel.search.completion").tag("outcome", "NEEDS_INPUT").timer()
        Assertions.assertThat(timer.count()).isEqualTo(1)
        Assertions.assertThat(timer.totalTime(TimeUnit.SECONDS)).isGreaterThanOrEqualTo(2.0)
    }

    private fun request(status: ChartSearchRequestStatus?): ChartSearchRequest {
        val request: ChartSearchRequest = Mockito.mock<ChartSearchRequest>(ChartSearchRequest::class.java)
        org.mockito.kotlin.whenever(request.status).thenReturn(status)
        org.mockito.kotlin.whenever(request.createdAt).thenReturn(Instant.parse("2026-01-01T00:00:00Z"))
        org.mockito.kotlin.whenever(request.completedAt).thenReturn(Instant.parse("2026-01-01T00:00:12Z"))
        return request
    }
}
