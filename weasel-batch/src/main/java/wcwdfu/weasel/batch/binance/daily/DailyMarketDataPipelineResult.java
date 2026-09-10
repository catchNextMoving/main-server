package wcwdfu.weasel.batch.binance.daily;

import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;

public record DailyMarketDataPipelineResult(
    Long runId,
    DailyMarketDataRunStatus status,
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
    long skippedFeatureCount
) {
}
