package wcwdfu.weasel.batch.search.feature;

import wcwdfu.weasel.market.collection.domain.FeatureStageDurations;
public record ChartWindowFeatureGenerationResult(
    int selectedSymbolCount,
    long generatedWindowCount,
    long affectedRowCount,
    long skippedWindowCount,
    FeatureStageDurations durations
) {
    public ChartWindowFeatureGenerationResult(int selectedSymbolCount, long generatedWindowCount,
        long affectedRowCount, long skippedWindowCount) {
        this(selectedSymbolCount, generatedWindowCount, affectedRowCount, skippedWindowCount, null);
    }
}
