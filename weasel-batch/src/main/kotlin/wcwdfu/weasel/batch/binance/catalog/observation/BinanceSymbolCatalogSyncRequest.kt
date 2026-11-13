package wcwdfu.weasel.batch.binance.catalog.observation

import org.springframework.core.env.Environment
import wcwdfu.weasel.batch.binance.config.BinanceJobProperties
import wcwdfu.weasel.market.symbol.domain.MarketType

@kotlin.jvm.JvmRecord
data class BinanceSymbolCatalogSyncRequest(
    val marketTypes: MutableList<MarketType>?,
    val quoteAssets: MutableList<String>?,
    val missingObservationThreshold: Int
) {
    companion object {
        fun from(environment: Environment): BinanceSymbolCatalogSyncRequest {
            var marketTypes = BinanceJobProperties.getOptionalMarketTypes(environment)
            if (marketTypes.isEmpty()) {
                marketTypes = java.util.List.of<MarketType>(MarketType.SPOT, MarketType.USD_M_FUTURES)
            }
            var quoteAssets = BinanceJobProperties.getOptionalCsv(
                environment,
                "quote-assets",
                "quote-asset",
                true
            )
            if (quoteAssets.isEmpty()) quoteAssets = mutableListOf<String>("USDT")

            val request = BinanceSymbolCatalogSyncRequest(
                marketTypes,
                quoteAssets,
                BinanceJobProperties.getInt(environment, "missing-observation-threshold", 3)
            )
            require(!request.marketTypes!!.contains(MarketType.COIN_M_FUTURES)) { "COIN_M_FUTURES symbol catalog sync is not supported yet." }
            require(request.missingObservationThreshold >= 1) { "missing-observation-threshold must be greater than zero." }
            return request
        }
    }
}
