package wcwdfu.weasel.batch.binance.recovery;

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
