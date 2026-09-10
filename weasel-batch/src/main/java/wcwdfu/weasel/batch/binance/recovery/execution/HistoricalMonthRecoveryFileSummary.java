package wcwdfu.weasel.batch.binance.recovery.execution;

record HistoricalMonthRecoveryFileSummary(
    int expectedFileCount,
    int importedFileCount,
    int failedFileCount,
    long sourceCandleRowCount
) {

    boolean allImported() {
        return importedFileCount == expectedFileCount && failedFileCount == 0;
    }
}
