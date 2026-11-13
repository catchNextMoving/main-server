package wcwdfu.weasel.market.api.response

@kotlin.jvm.JvmRecord
data class MarketCatalogResponse(
    val defaultListingId: String?,
    val assetClasses: MutableList<MarketCatalogAssetClassResponse>?,
    val exchanges: MutableList<MarketCatalogExchangeResponse>?,
    val instrumentTypes: MutableList<MarketCatalogInstrumentTypeResponse>?,
    val symbols: MutableList<MarketListingResponse>?
)
