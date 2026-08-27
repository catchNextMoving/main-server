package wcwdfu.weasel.batch.binance.recovery;

import java.time.YearMonth;

public record HistoricalMonthRecoveryResult(
    YearMonth targetMonth,
    int catalogSymbolCount,
    int monthSourceSymbolCount,
    int taskCount,
    int completedTaskCount,
    int failedTaskCount,
    int sourceIncompleteTaskCount,
    int importedFileCount,
    long sourceCandleRowCount,
    int aggregatedRowCount,
    long generatedFeatureCount,
    long affectedFeatureCount,
    long skippedFeatureCount
) {
}
