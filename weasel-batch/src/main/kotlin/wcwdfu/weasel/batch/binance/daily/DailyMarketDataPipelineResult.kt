package wcwdfu.weasel.batch.binance.daily

import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus

@kotlin.jvm.JvmRecord
data class DailyMarketDataPipelineResult(
    val runId: Long?,
    val status: DailyMarketDataRunStatus?,
    val expectedSymbolCount: Int,
    val completedSymbolCount: Int,
    val staleSymbolCount: Int,
    val failedSymbolCount: Int,
    val retryExhaustedSymbolCount: Int,
    val pendingSymbolCount: Int,
    val expectedFileCount: Int,
    val readyFileCount: Int,
    val missingFileCount: Int,
    val checkErrorFileCount: Int,
    val importedFileCount: Int,
    val failedFileCount: Int,
    val sourceCandleRowCount: Long,
    val aggregatedRowCount: Int,
    val generatedFeatureCount: Long,
    val affectedFeatureCount: Long,
    val skippedFeatureCount: Long
)
