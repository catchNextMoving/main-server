package wcwdfu.weasel.batch.binance.daily.execution

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.function.Supplier

@Service
class DailyMarketDataSymbolRunStateService(
    private val symbolRunRepository: DailyMarketDataSymbolRunRepository,
    private val clock: Clock
) {

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    fun processableTargets(runId: Long?): MutableList<DailySymbolPipelineTarget> {
        return symbolRunRepository.findAllByDailyRunIdOrderByIdAsc(runId).stream()
            .filter { symbolRun: DailyMarketDataSymbolRun -> isPipelineStatus(symbolRun.getStatus()) }
            .map<DailySymbolPipelineTarget> { symbolRun: DailyMarketDataSymbolRun ->
                DailySymbolPipelineTarget(
                    symbolRun.id,
                    symbolRun.marketSymbol!!.getMarketType(),
                    symbolRun.marketSymbol!!.symbol!!
                )
            }
            .toList()
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun claim(symbolRunId: Long?, executionToken: String?, leaseDuration: Duration): DailyMarketDataRunStatus? {
        val symbolRun = locked(symbolRunId)
        val now = Instant.now(clock)
        if (!symbolRun.claimPipeline(executionToken!!, now, now.plus(leaseDuration))) return null
        return symbolRunRepository.saveAndFlush<DailyMarketDataSymbolRun>(symbolRun).getStatus()
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun recordIngestionProgress(
        symbolRunId: Long?,
        executionToken: String?,
        summary: DailyPipelineFileSummary
    ) {
        val symbolRun = locked(symbolRunId)
        symbolRun.recordIngestionProgress(
            executionToken,
            summary.importedFileCount,
            summary.failedFileCount,
            summary.sourceCandleRowCount
        )
        symbolRunRepository.saveAndFlush<DailyMarketDataSymbolRun>(symbolRun)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun completeIngestion(
        symbolRunId: Long?,
        executionToken: String?,
        summary: DailyPipelineFileSummary,
        leaseDuration: Duration
    ) {
        val symbolRun = locked(symbolRunId)
        val now = Instant.now(clock)
        symbolRun.completeIngestion(
            executionToken,
            summary.importedFileCount,
            summary.failedFileCount,
            summary.sourceCandleRowCount,
            now,
            now.plus(leaseDuration)
        )
        symbolRunRepository.saveAndFlush<DailyMarketDataSymbolRun>(symbolRun)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun completeAggregation(
        symbolRunId: Long?,
        executionToken: String?,
        aggregatedRowCount: Int,
        leaseDuration: Duration
    ) {
        val symbolRun = locked(symbolRunId)
        val now = Instant.now(clock)
        symbolRun.completeAggregation(executionToken, aggregatedRowCount, now, now.plus(leaseDuration))
        symbolRunRepository.saveAndFlush<DailyMarketDataSymbolRun>(symbolRun)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun completeFeatures(
        symbolRunId: Long?,
        executionToken: String?,
        result: ChartWindowFeatureGenerationResult
    ) {
        val symbolRun = locked(symbolRunId)
        symbolRun.completeFeatures(
            executionToken,
            result.generatedWindowCount,
            result.affectedRowCount,
            result.skippedWindowCount,
            Instant.now(clock),
            result.durations
        )
        symbolRunRepository.saveAndFlush<DailyMarketDataSymbolRun>(symbolRun)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun failIfOwned(symbolRunId: Long?, executionToken: String, failure: RuntimeException) {
        val symbolRun = locked(symbolRunId)
        if (executionToken != symbolRun.pipelineExecutionToken) return
        val message = if (failure.message == null) failure.javaClass.getSimpleName() else failure.message
        symbolRun.failPipeline(executionToken, message, Instant.now(clock))
        symbolRunRepository.saveAndFlush<DailyMarketDataSymbolRun>(symbolRun)
    }

    private fun locked(symbolRunId: Long?): DailyMarketDataSymbolRun {
        return symbolRunRepository.findByIdForUpdate(symbolRunId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Daily symbol run not found: " + symbolRunId) })
    }

    private fun isPipelineStatus(status: DailyMarketDataRunStatus?): Boolean {
        return status == DailyMarketDataRunStatus.READY || status == DailyMarketDataRunStatus.INGESTING || status == DailyMarketDataRunStatus.AGGREGATING || status == DailyMarketDataRunStatus.GENERATING_FEATURES || status == DailyMarketDataRunStatus.FAILED
    }
}
