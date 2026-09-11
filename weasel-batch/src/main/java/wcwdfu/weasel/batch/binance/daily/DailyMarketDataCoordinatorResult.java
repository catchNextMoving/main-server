package wcwdfu.weasel.batch.binance.daily;

import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.AFFECTED_FEATURE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.AGGREGATED_ROW_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.CHECK_ERROR_FILE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.COMPLETED_RUN_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.COMPLETED_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.EXPECTED_FILE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.EXPECTED_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.FAILED_FILE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.FAILED_RUN_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.FAILED_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.GENERATED_FEATURE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.IMPORTED_FILE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.MISSING_FILE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.PENDING_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.PLANNED_RUN_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.READY_FILE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.RETRY_EXHAUSTED_RUN_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.RETRY_EXHAUSTED_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.SKIPPED_FEATURE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.SOURCE_CANDLE_ROW_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.STALE_RUN_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.STALE_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.WAITING_RUN_COUNT;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record DailyMarketDataCoordinatorResult(
    int plannedRunCount,
    int completedRunCount,
    int waitingRunCount,
    int staleRunCount,
    int failedRunCount,
    int retryExhaustedRunCount,
    int expectedSymbolCount,
    int completedSymbolCount,
    int staleSymbolCount,
    int failedSymbolCount,
    int retryExhaustedSymbolCount,
    int pendingSymbolCount,
    int expectedFileCount,
    int readyFileCount,
    int missingFileCount,
    int checkErrorFileCount,
    int importedFileCount,
    int failedFileCount,
    long sourceCandleRowCount,
    int aggregatedRowCount,
    long generatedFeatureCount,
    long affectedFeatureCount,
    long skippedFeatureCount,
    List<LocalDate> targetDays
) {

    public Map<String, Number> metrics() {
        Map<String, Number> metrics = new LinkedHashMap<>();
        metrics.put(PLANNED_RUN_COUNT, plannedRunCount);
        metrics.put(COMPLETED_RUN_COUNT, completedRunCount);
        metrics.put(WAITING_RUN_COUNT, waitingRunCount);
        metrics.put(STALE_RUN_COUNT, staleRunCount);
        metrics.put(FAILED_RUN_COUNT, failedRunCount);
        metrics.put(RETRY_EXHAUSTED_RUN_COUNT, retryExhaustedRunCount);
        metrics.put(EXPECTED_SYMBOL_COUNT, expectedSymbolCount);
        metrics.put(COMPLETED_SYMBOL_COUNT, completedSymbolCount);
        metrics.put(STALE_SYMBOL_COUNT, staleSymbolCount);
        metrics.put(FAILED_SYMBOL_COUNT, failedSymbolCount);
        metrics.put(RETRY_EXHAUSTED_SYMBOL_COUNT, retryExhaustedSymbolCount);
        metrics.put(PENDING_SYMBOL_COUNT, pendingSymbolCount);
        metrics.put(EXPECTED_FILE_COUNT, expectedFileCount);
        metrics.put(READY_FILE_COUNT, readyFileCount);
        metrics.put(MISSING_FILE_COUNT, missingFileCount);
        metrics.put(CHECK_ERROR_FILE_COUNT, checkErrorFileCount);
        metrics.put(IMPORTED_FILE_COUNT, importedFileCount);
        metrics.put(FAILED_FILE_COUNT, failedFileCount);
        metrics.put(SOURCE_CANDLE_ROW_COUNT, sourceCandleRowCount);
        metrics.put(AGGREGATED_ROW_COUNT, aggregatedRowCount);
        metrics.put(GENERATED_FEATURE_COUNT, generatedFeatureCount);
        metrics.put(AFFECTED_FEATURE_COUNT, affectedFeatureCount);
        metrics.put(SKIPPED_FEATURE_COUNT, skippedFeatureCount);
        return Map.copyOf(metrics);
    }
}
