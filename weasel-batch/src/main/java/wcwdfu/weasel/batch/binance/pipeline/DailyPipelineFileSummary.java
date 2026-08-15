package wcwdfu.weasel.batch.binance.pipeline;

record DailyPipelineFileSummary(
    int expectedFileCount,
    int importedFileCount,
    int failedFileCount
) {

    boolean allImported() {
        return expectedFileCount == importedFileCount && failedFileCount == 0;
    }
}
