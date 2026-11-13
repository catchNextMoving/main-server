package wcwdfu.weasel.market.api.response

@kotlin.jvm.JvmRecord
data class MarketCatalogExchangeResponse(
    val id: String?,
    val label: String?,
    val assetClasses: MutableList<String>?
)
