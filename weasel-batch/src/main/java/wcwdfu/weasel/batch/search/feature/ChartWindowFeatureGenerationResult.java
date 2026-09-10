package wcwdfu.weasel.batch.search.feature;



public record ChartWindowFeatureGenerationResult(
    int selectedSymbolCount,
    long generatedWindowCount,
    long affectedRowCount,
    long skippedWindowCount
) {
}
