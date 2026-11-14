package wcwdfu.weasel.search.service

import java.util.EnumMap

import io.micrometer.core.instrument.MeterRegistry
import io.micrometer.core.instrument.Timer
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus
import java.time.Duration
import java.time.Instant
import java.util.*

@Component
class ChartSearchMetrics(registry: MeterRegistry) {
    private val completionTimers: MutableMap<ChartSearchRequestStatus, Timer> =
        EnumMap<ChartSearchRequestStatus, Timer>(
            ChartSearchRequestStatus::class.java
        )

    init {
        for (outcome in arrayOf<ChartSearchRequestStatus>(
            ChartSearchRequestStatus.SUCCEEDED, ChartSearchRequestStatus.FAILED,
            ChartSearchRequestStatus.NEEDS_INPUT
        )) {
            completionTimers.put(
                outcome, Timer.builder("weasel.search.completion")
                    .description("Request creation to committed outcome, including queue wait and retries")
                    .tag("outcome", outcome.name)
                    .register(registry)
            )
        }
    }

    // Called only by a locked state transition, never by stream delivery/replay.
    fun recordOutcomeAfterCommit(request: ChartSearchRequest) {
        val timer = completionTimers.get(request.status)
        if (timer == null || request.createdAt == null) return
        val endedAt = if (request.completedAt == null) Instant.now() else request.completedAt
        val duration = Duration.between(request.createdAt, endedAt)
        if (duration.isNegative()) return
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            timer.record(duration)
            return
        }
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() { timer.record(duration) }
        })
    }
}
