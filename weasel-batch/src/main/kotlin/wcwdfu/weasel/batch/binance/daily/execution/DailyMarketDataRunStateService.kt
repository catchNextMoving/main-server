package wcwdfu.weasel.batch.binance.daily.execution

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineResult
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRunSummary
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository
import java.time.Clock
import java.time.Instant
import java.util.function.Supplier

@Service
class DailyMarketDataRunStateService(
    private val runRepository: DailyMarketDataRunRepository,
    private val symbolRunRepository: DailyMarketDataSymbolRunRepository,
    private val clock: Clock
) {

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun summarizeAndResult(runId: Long?): DailyMarketDataPipelineResult {
        val run = lockedRun(runId)
        val symbolRuns = symbolRunRepository
            .findAllByDailyRunIdOrderByIdAsc(runId)
        val summary = DailyMarketDataSymbolRunSummary.from(symbolRuns)
        run.summarizeSymbolRuns(summary, Instant.now(clock))
        runRepository.saveAndFlush<DailyMarketDataRun>(run)
        return result(run, summary)
    }

    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    fun result(runId: Long): DailyMarketDataPipelineResult {
        val run = runRepository.findById(runId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Daily market data run not found: " + runId) })
        val symbolRuns = symbolRunRepository
            .findAllByDailyRunIdOrderByIdAsc(runId)
        val summary = DailyMarketDataSymbolRunSummary.from(symbolRuns)
        return result(run, summary)
    }

    private fun result(
        run: DailyMarketDataRun,
        summary: DailyMarketDataSymbolRunSummary
    ): DailyMarketDataPipelineResult {
        return DailyMarketDataPipelineResult(
            run.id,
            run.status,
            summary.symbolRunCount,
            summary.completedSymbolCount,
            summary.staleSymbolCount,
            summary.failedSymbolCount,
            summary.retryExhaustedSymbolCount,
            summary.pendingSymbolCount(),
            run.expectedFileCount,
            run.readyFileCount,
            run.missingFileCount,
            run.checkErrorFileCount,
            run.importedFileCount,
            run.failedFileCount,
            run.sourceCandleRowCount,
            run.aggregatedRowCount,
            run.generatedFeatureCount,
            run.affectedFeatureCount,
            run.skippedFeatureCount
        )
    }

    private fun lockedRun(runId: Long?): DailyMarketDataRun {
        return runRepository.findByIdForUpdate(runId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Daily market data run not found: " + runId) })
    }
}
