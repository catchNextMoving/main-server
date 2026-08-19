package wcwdfu.weasel.batch.binance.pipeline;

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
