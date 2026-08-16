package wcwdfu.weasel.market.collection.domain;

import java.util.Collection;
import java.util.EnumSet;

public record DailyMarketDataSymbolRunSummary(
    int symbolRunCount,
    int completedSymbolCount,
    int staleSymbolCount,
    int failedSymbolCount,
    int retryExhaustedSymbolCount,
    int activeSymbolCount,
    int importedFileCount,
    int failedFileCount,
    int aggregatedRowCount,
    long generatedFeatureCount,
    long affectedFeatureCount,
    long skippedFeatureCount
) {

    private static final EnumSet<DailyMarketDataRunStatus> ACTIVE_STATUSES = EnumSet.of(
        DailyMarketDataRunStatus.READY,
        DailyMarketDataRunStatus.INGESTING,
        DailyMarketDataRunStatus.AGGREGATING,
        DailyMarketDataRunStatus.GENERATING_FEATURES
    );

    public static DailyMarketDataSymbolRunSummary from(
        Collection<DailyMarketDataSymbolRun> symbolRuns
    ) {
        int completedCount = 0;
        int staleCount = 0;
        int failedCount = 0;
        int retryExhaustedCount = 0;
        int activeCount = 0;
        int importedFileCount = 0;
        int failedFileCount = 0;
        int aggregatedRowCount = 0;
        long generatedFeatureCount = 0;
        long affectedFeatureCount = 0;
        long skippedFeatureCount = 0;

        for (DailyMarketDataSymbolRun symbolRun : symbolRuns) {
            DailyMarketDataRunStatus status = symbolRun.getStatus();
            if (status == DailyMarketDataRunStatus.COMPLETED) {
                completedCount++;
            } else if (status == DailyMarketDataRunStatus.STALE) {
                staleCount++;
            } else if (status == DailyMarketDataRunStatus.FAILED) {
                failedCount++;
            } else if (status == DailyMarketDataRunStatus.RETRY_EXHAUSTED) {
                retryExhaustedCount++;
            } else if (ACTIVE_STATUSES.contains(status)) {
                activeCount++;
            }
            importedFileCount += symbolRun.getImportedFileCount();
            failedFileCount += symbolRun.getFailedFileCount();
            aggregatedRowCount += symbolRun.getAggregatedRowCount();
            generatedFeatureCount += symbolRun.getGeneratedFeatureCount();
            affectedFeatureCount += symbolRun.getAffectedFeatureCount();
            skippedFeatureCount += symbolRun.getSkippedFeatureCount();
        }

        return new DailyMarketDataSymbolRunSummary(
            symbolRuns.size(),
            completedCount,
            staleCount,
            failedCount,
            retryExhaustedCount,
            activeCount,
            importedFileCount,
            failedFileCount,
            aggregatedRowCount,
            generatedFeatureCount,
            affectedFeatureCount,
            skippedFeatureCount
        );
    }

    public int pendingSymbolCount() {
        return symbolRunCount - completedSymbolCount - staleSymbolCount
            - failedSymbolCount - retryExhaustedSymbolCount;
    }
}
