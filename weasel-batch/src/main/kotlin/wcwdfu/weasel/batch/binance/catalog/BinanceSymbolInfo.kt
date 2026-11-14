package wcwdfu.weasel.batch.binance.catalog

import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Instant

@kotlin.jvm.JvmRecord
data class BinanceSymbolInfo(
    val marketType: MarketType?,
    val symbol: String?,
    val baseAsset: String?,
    val quoteAsset: String?,
    val status: MarketSymbolStatus?,
    val providerStatus: String?,
    val providerListedAt: Instant?,
    val providerDelistedAt: Instant?
)
