package wcwdfu.weasel.batch.search.feature.generation

@kotlin.jvm.JvmRecord
data class ChartWindowFeatureSymbol(
    val id: Long,
    val exchange: String?,
    val marketType: String?,
    val symbol: String?
)
