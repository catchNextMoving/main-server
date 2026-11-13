package wcwdfu.weasel.market.api.response

@kotlin.jvm.JvmRecord
data class MarketCandleResponse(
    val listingId: String?,
    val assetClass: String?,
    val exchange: String?,
    val instrumentType: String?,
    val market: String?,
    val symbol: String?,
    val dataProvider: String?,
    val timeframe: String?,
    val candles: MutableList<MarketCandleDataResponse>?
)
