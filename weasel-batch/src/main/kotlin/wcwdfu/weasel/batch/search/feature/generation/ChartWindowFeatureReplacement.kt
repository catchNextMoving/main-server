package wcwdfu.weasel.batch.search.feature.generation

class ChartWindowFeatureReplacement @kotlin.jvm.JvmOverloads constructor(
    val windowSize: Int,
    val marketSymbolId: Long,
    val interval: String?,
    val featureVersion: String?,
    val targetRange: ChartWindowFeatureTargetRange?,
    rows: MutableList<ChartWindowFeatureRow>?,
    val knownEmpty: Boolean = false
) {
    override fun equals(other: Any?): Boolean = this === other || other is ChartWindowFeatureReplacement && this.windowSize == other.windowSize && this.marketSymbolId == other.marketSymbolId && this.interval == other.interval && this.featureVersion == other.featureVersion && this.targetRange == other.targetRange && this.rows == other.rows && this.knownEmpty == other.knownEmpty

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(windowSize)
        result = 31 * result + java.util.Objects.hashCode(marketSymbolId)
        result = 31 * result + java.util.Objects.hashCode(interval)
        result = 31 * result + java.util.Objects.hashCode(featureVersion)
        result = 31 * result + java.util.Objects.hashCode(targetRange)
        result = 31 * result + java.util.Objects.hashCode(rows)
        result = 31 * result + java.util.Objects.hashCode(knownEmpty)
        return result
    }

    val rows: MutableList<ChartWindowFeatureRow>?

    init {
        var rows = rows
        rows = java.util.List.copyOf<ChartWindowFeatureRow>(rows)
        this.rows = rows
    }
}
