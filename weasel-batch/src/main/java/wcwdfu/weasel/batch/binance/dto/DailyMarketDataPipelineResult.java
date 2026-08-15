package wcwdfu.weasel.batch.binance.dto;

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
    int importedFileCount,
    int failedFileCount,
    int aggregatedRowCount,
    long generatedFeatureCount,
    long affectedFeatureCount,
    long skippedFeatureCount
) {
}
