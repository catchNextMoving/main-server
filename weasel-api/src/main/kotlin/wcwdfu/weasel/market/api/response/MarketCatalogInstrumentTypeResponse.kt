package wcwdfu.weasel.market.api.response

@kotlin.jvm.JvmRecord
data class MarketCatalogInstrumentTypeResponse(
    val id: String?,
    val label: String?,
    val assetClass: String?,
    val exchange: String?,
    val productForm: String?,
    val market: String?
)
