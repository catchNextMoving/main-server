package wcwdfu.weasel.batch.binance.daily.execution;

record DailyPipelineFileSummary(
    int expectedFileCount,
    int importedFileCount,
    int failedFileCount,
    long sourceCandleRowCount
) {

    boolean allImported() {
        return expectedFileCount == importedFileCount && failedFileCount == 0;
    }
}
