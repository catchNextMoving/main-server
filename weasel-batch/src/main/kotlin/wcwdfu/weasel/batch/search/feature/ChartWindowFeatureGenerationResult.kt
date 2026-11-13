package wcwdfu.weasel.batch.search.feature

import wcwdfu.weasel.market.collection.domain.FeatureStageDurations

@kotlin.jvm.JvmRecord
data class ChartWindowFeatureGenerationResult(
    val selectedSymbolCount: Int,
    val generatedWindowCount: Long,
    val affectedRowCount: Long,
    val skippedWindowCount: Long,
    val durations: FeatureStageDurations?
) {
    constructor(
        selectedSymbolCount: Int, generatedWindowCount: Long,
        affectedRowCount: Long, skippedWindowCount: Long
    ) : this(selectedSymbolCount, generatedWindowCount, affectedRowCount, skippedWindowCount, null)
}
