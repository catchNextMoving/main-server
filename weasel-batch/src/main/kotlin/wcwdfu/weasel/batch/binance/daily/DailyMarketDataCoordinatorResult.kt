package wcwdfu.weasel.batch.binance.daily

import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract
import java.time.LocalDate

@kotlin.jvm.JvmRecord
data class DailyMarketDataCoordinatorResult(
    val plannedRunCount: Int,
    val completedRunCount: Int,
    val waitingRunCount: Int,
    val staleRunCount: Int,
    val failedRunCount: Int,
    val retryExhaustedRunCount: Int,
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
    val skippedFeatureCount: Long,
    val targetDays: MutableList<LocalDate>?
) {
    fun metrics(): MutableMap<String, Number>? {
        val metrics: MutableMap<String, Number> = LinkedHashMap<String, Number>()
        metrics.put(BinanceBatchObservationContract.PLANNED_RUN_COUNT, plannedRunCount)
        metrics.put(BinanceBatchObservationContract.COMPLETED_RUN_COUNT, completedRunCount)
        metrics.put(BinanceBatchObservationContract.WAITING_RUN_COUNT, waitingRunCount)
        metrics.put(BinanceBatchObservationContract.STALE_RUN_COUNT, staleRunCount)
        metrics.put(BinanceBatchObservationContract.FAILED_RUN_COUNT, failedRunCount)
        metrics.put(BinanceBatchObservationContract.RETRY_EXHAUSTED_RUN_COUNT, retryExhaustedRunCount)
        metrics.put(BinanceBatchObservationContract.EXPECTED_SYMBOL_COUNT, expectedSymbolCount)
        metrics.put(BinanceBatchObservationContract.COMPLETED_SYMBOL_COUNT, completedSymbolCount)
        metrics.put(BinanceBatchObservationContract.STALE_SYMBOL_COUNT, staleSymbolCount)
        metrics.put(BinanceBatchObservationContract.FAILED_SYMBOL_COUNT, failedSymbolCount)
        metrics.put(BinanceBatchObservationContract.RETRY_EXHAUSTED_SYMBOL_COUNT, retryExhaustedSymbolCount)
        metrics.put(BinanceBatchObservationContract.PENDING_SYMBOL_COUNT, pendingSymbolCount)
        metrics.put(BinanceBatchObservationContract.EXPECTED_FILE_COUNT, expectedFileCount)
        metrics.put(BinanceBatchObservationContract.READY_FILE_COUNT, readyFileCount)
        metrics.put(BinanceBatchObservationContract.MISSING_FILE_COUNT, missingFileCount)
        metrics.put(BinanceBatchObservationContract.CHECK_ERROR_FILE_COUNT, checkErrorFileCount)
        metrics.put(BinanceBatchObservationContract.IMPORTED_FILE_COUNT, importedFileCount)
        metrics.put(BinanceBatchObservationContract.FAILED_FILE_COUNT, failedFileCount)
        metrics.put(BinanceBatchObservationContract.SOURCE_CANDLE_ROW_COUNT, sourceCandleRowCount)
        metrics.put(BinanceBatchObservationContract.AGGREGATED_ROW_COUNT, aggregatedRowCount)
        metrics.put(BinanceBatchObservationContract.GENERATED_FEATURE_COUNT, generatedFeatureCount)
        metrics.put(BinanceBatchObservationContract.AFFECTED_FEATURE_COUNT, affectedFeatureCount)
        metrics.put(BinanceBatchObservationContract.SKIPPED_FEATURE_COUNT, skippedFeatureCount)
        return java.util.Map.copyOf<String, Number>(metrics)
    }
}
