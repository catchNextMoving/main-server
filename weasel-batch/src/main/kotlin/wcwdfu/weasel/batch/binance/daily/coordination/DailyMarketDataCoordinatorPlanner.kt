package wcwdfu.weasel.batch.binance.daily.coordination

import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository
import java.time.Instant
import java.time.LocalDate

@Component
class DailyMarketDataCoordinatorPlanner(
    private val runRepository: DailyMarketDataRunRepository
) {

    @Transactional
    fun plan(request: DailyMarketDataCoordinatorRequest, now: Instant): MutableList<LocalDate>? {
        val currentTargetDay = request.pipelineRequest!!.sourceCheckRequest!!.targetDay
        val scopeKey = request.pipelineRequest.sourceCheckRequest.scopeKey()
        val incompleteRuns = runRepository.findIncompleteRuns(
            scopeKey,
            currentTargetDay,
            DailyMarketDataRunStatus.COMPLETED
        )
        val currentRun = incompleteRuns.stream()
            .filter { run: DailyMarketDataRun -> run.targetDay == currentTargetDay }
            .findFirst()
            .orElse(null)
        val currentRunExists = currentRun != null || runRepository
            .findByTargetDayAndScopeKey(currentTargetDay, scopeKey)
            .isPresent()

        val result: MutableList<LocalDate> = ArrayList<LocalDate>()
        val backlogLimit = if (currentRunExists) request.maxRunsPerExecution else request.maxRunsPerExecution - 1
        for (run in incompleteRuns) {
            if (run.targetDay == currentTargetDay || !isDue(run, now)) continue
            if (result.size >= backlogLimit) break
            result.add(run.targetDay!!)
        }

        if (!currentRunExists || (currentRun != null && isDue(currentRun, now))) {
            if (result.size == request.maxRunsPerExecution) result.removeAt(result.size - 1)
            result.add(currentTargetDay!!)
        }
        return java.util.List.copyOf<LocalDate>(result)
    }

    private fun isDue(run: DailyMarketDataRun, now: Instant): Boolean {
        if (run.status == DailyMarketDataRunStatus.STALE
            || run.status == DailyMarketDataRunStatus.RETRY_EXHAUSTED
        ) { return false }
        if (run.status != DailyMarketDataRunStatus.PREPARING && run.status != DailyMarketDataRunStatus.WAITING_SOURCE && run.status != DailyMarketDataRunStatus.SOURCE_NOT_READY) {
            return true
        }
        return run.nextSourceCheckAt == null || !run.nextSourceCheckAt!!.isAfter(now)
    }
}
