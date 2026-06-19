package wcwdfu.weasel.batch.search.dto;

public record ChartWindowFeatureGenerationResult(
    int selectedSymbolCount,
    int generatedWindowCount,
    int affectedRowCount
) {
}
