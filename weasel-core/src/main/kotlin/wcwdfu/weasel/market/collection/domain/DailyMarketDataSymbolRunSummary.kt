package wcwdfu.weasel.market.collection.domain

import java.util.EnumSet

import java.util.*

@kotlin.jvm.JvmRecord
data class DailyMarketDataSymbolRunSummary(
    val symbolRunCount: Int,
    val completedSymbolCount: Int,
    val staleSymbolCount: Int,
    val failedSymbolCount: Int,
    val retryExhaustedSymbolCount: Int,
    val activeSymbolCount: Int,
    val importedFileCount: Int,
    val failedFileCount: Int,
    val sourceCandleRowCount: Long,
    val aggregatedRowCount: Int,
    val generatedFeatureCount: Long,
    val affectedFeatureCount: Long,
    val skippedFeatureCount: Long
) {
    fun pendingSymbolCount(): Int {
        return (symbolRunCount - completedSymbolCount - staleSymbolCount
                - failedSymbolCount - retryExhaustedSymbolCount)
    }

    companion object {
        private val ACTIVE_STATUSES: EnumSet<DailyMarketDataRunStatus> = EnumSet.of<DailyMarketDataRunStatus>(
            DailyMarketDataRunStatus.READY,
            DailyMarketDataRunStatus.INGESTING,
            DailyMarketDataRunStatus.AGGREGATING,
            DailyMarketDataRunStatus.GENERATING_FEATURES
        )

        fun from(
            symbolRuns: MutableCollection<DailyMarketDataSymbolRun>
        ): DailyMarketDataSymbolRunSummary {
            var completedCount = 0
            var staleCount = 0
            var failedCount = 0
            var retryExhaustedCount = 0
            var activeCount = 0
            var importedFileCount = 0
            var failedFileCount = 0
            var sourceCandleRowCount: Long = 0
            var aggregatedRowCount = 0
            var generatedFeatureCount: Long = 0
            var affectedFeatureCount: Long = 0
            var skippedFeatureCount: Long = 0

            for (symbolRun in symbolRuns) {
                val status = symbolRun.getStatus()
                if (status == DailyMarketDataRunStatus.COMPLETED) completedCount++ else if (status == DailyMarketDataRunStatus.STALE) {
                    staleCount++
                } else if (status == DailyMarketDataRunStatus.FAILED) {
                    failedCount++
                } else if (status == DailyMarketDataRunStatus.RETRY_EXHAUSTED) {
                    retryExhaustedCount++
                } else if (ACTIVE_STATUSES.contains(status)) {
                    activeCount++
                }
                importedFileCount += symbolRun.importedFileCount
                failedFileCount += symbolRun.failedFileCount
                sourceCandleRowCount += symbolRun.sourceCandleRowCount
                aggregatedRowCount += symbolRun.aggregatedRowCount
                generatedFeatureCount += symbolRun.generatedFeatureCount
                affectedFeatureCount += symbolRun.affectedFeatureCount
                skippedFeatureCount += symbolRun.skippedFeatureCount
            }

            return DailyMarketDataSymbolRunSummary(
                symbolRuns.size,
                completedCount,
                staleCount,
                failedCount,
                retryExhaustedCount,
                activeCount,
                importedFileCount,
                failedFileCount,
                sourceCandleRowCount,
                aggregatedRowCount,
                generatedFeatureCount,
                affectedFeatureCount,
                skippedFeatureCount
            )
        }
    }
}
