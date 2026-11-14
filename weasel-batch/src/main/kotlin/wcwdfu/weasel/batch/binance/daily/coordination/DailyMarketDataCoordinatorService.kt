package wcwdfu.weasel.batch.binance.daily.coordination

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorResult
import wcwdfu.weasel.batch.binance.daily.execution.DailyMarketDataPipelineService
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

@Service
class DailyMarketDataCoordinatorService(
    private val planner: DailyMarketDataCoordinatorPlanner,
    private val pipelineService: DailyMarketDataPipelineService,
    private val executionAuditService: DailyBatchExecutionAuditService,
    private val clock: Clock
) {

    fun plan(request: DailyMarketDataCoordinatorRequest): MutableList<LocalDate>? {
        return planner.plan(request, Instant.now(clock))
    }

    fun coordinate(
        request: DailyMarketDataCoordinatorRequest,
        targetDays: MutableList<LocalDate>,
        springBatchExecutionId: Long?
    ): DailyMarketDataCoordinatorResult {
        var completedCount = 0
        var waitingCount = 0
        var staleCount = 0
        var failedCount = 0
        var retryExhaustedCount = 0
        var expectedSymbolCount = 0
        var completedSymbolCount = 0
        var staleSymbolCount = 0
        var failedSymbolCount = 0
        var retryExhaustedSymbolCount = 0
        var pendingSymbolCount = 0
        var expectedFileCount = 0
        var readyFileCount = 0
        var missingFileCount = 0
        var checkErrorFileCount = 0
        var importedFileCount = 0
        var failedFileCount = 0
        var sourceCandleRowCount: Long = 0
        var aggregatedRowCount = 0
        var generatedFeatureCount: Long = 0
        var affectedFeatureCount: Long = 0
        var skippedFeatureCount: Long = 0
        for (targetDay in targetDays) {
            val targetStartedAt = Instant.now(clock)
            var targetRunId: Long? = null
            var targetStatus: DailyMarketDataRunStatus? = DailyMarketDataRunStatus.FAILED
            executionAuditService.startTarget(springBatchExecutionId, targetDay, targetStartedAt)
            try {
                val result = pipelineService.run(
                    request.pipelineRequest!!.withTargetDay(targetDay)
                )
                targetRunId = result!!.runId
                targetStatus = result.status
                expectedSymbolCount += result.expectedSymbolCount
                completedSymbolCount += result.completedSymbolCount
                staleSymbolCount += result.staleSymbolCount
                failedSymbolCount += result.failedSymbolCount
                retryExhaustedSymbolCount += result.retryExhaustedSymbolCount
                pendingSymbolCount += result.pendingSymbolCount
                expectedFileCount += result.expectedFileCount
                readyFileCount += result.readyFileCount
                missingFileCount += result.missingFileCount
                checkErrorFileCount += result.checkErrorFileCount
                importedFileCount += result.importedFileCount
                failedFileCount += result.failedFileCount
                sourceCandleRowCount += result.sourceCandleRowCount
                aggregatedRowCount += result.aggregatedRowCount
                generatedFeatureCount += result.generatedFeatureCount
                affectedFeatureCount += result.affectedFeatureCount
                skippedFeatureCount += result.skippedFeatureCount
                if (result.status == DailyMarketDataRunStatus.COMPLETED) completedCount++ else if (result.status == DailyMarketDataRunStatus.STALE) {
                    staleCount++
                } else if (result.status == DailyMarketDataRunStatus.FAILED) {
                    failedCount++
                } else if (result.status == DailyMarketDataRunStatus.RETRY_EXHAUSTED) {
                    retryExhaustedCount++
                } else {
                    waitingCount++
                }
            } catch (failure: RuntimeException) {
                failedCount++
                log.warn(
                    "Daily coordinator target failed and will be retried later. targetDay={}, error={}",
                    targetDay,
                    failure.message,
                    failure
                )
            } finally {
                executionAuditService.completeTarget(
                    springBatchExecutionId,
                    targetDay,
                    targetRunId,
                    targetStatus!!,
                    Instant.now(clock)
                )
            }
        }
        return DailyMarketDataCoordinatorResult(
            targetDays.size,
            completedCount,
            waitingCount,
            staleCount,
            failedCount,
            retryExhaustedCount,
            expectedSymbolCount,
            completedSymbolCount,
            staleSymbolCount,
            failedSymbolCount,
            retryExhaustedSymbolCount,
            pendingSymbolCount,
            expectedFileCount,
            readyFileCount,
            missingFileCount,
            checkErrorFileCount,
            importedFileCount,
            failedFileCount,
            sourceCandleRowCount,
            aggregatedRowCount,
            generatedFeatureCount,
            affectedFeatureCount,
            skippedFeatureCount,
            targetDays
        )
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(DailyMarketDataCoordinatorService::class.java)
    }
}
