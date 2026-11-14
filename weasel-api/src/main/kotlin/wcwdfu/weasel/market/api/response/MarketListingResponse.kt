package wcwdfu.weasel.market.api.response

@kotlin.jvm.JvmRecord
data class MarketListingResponse(
    val id: String?,
    val assetClass: String?,
    val exchange: String?,
    val instrumentType: String?,
    val productForm: String?,
    val marketType: String?,
    val market: String?,
    val symbol: String?,
    val status: String?,
    val tradingSupported: Boolean,
    val displayName: String?,
    val baseSymbol: String?,
    val quoteSymbol: String?,
    val dataProvider: String?,
    val currency: String?,
    val supportedTimeframes: MutableList<String>?
)
