package wcwdfu.weasel.batch.search.dto;

public record ChartWindowFeatureGenerationResult(
    int selectedSymbolCount,
    long generatedWindowCount,
    long affectedRowCount,
    long skippedWindowCount
) {
}
