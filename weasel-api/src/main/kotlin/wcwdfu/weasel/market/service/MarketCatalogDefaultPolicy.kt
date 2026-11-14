package wcwdfu.weasel.market.service

import org.springframework.stereotype.Component
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus

@Component
class MarketCatalogDefaultPolicy {
    fun resolveListingId(symbols: MutableList<MarketSymbol>): String? {
        return symbols.stream()
            .filter { symbol: MarketSymbol -> DEFAULT_ASSET_CLASS == symbol.assetClass }
            .filter { symbol: MarketSymbol -> DEFAULT_EXCHANGE == symbol.exchangeCode }
            .filter { symbol: MarketSymbol -> DEFAULT_MARKET_TYPE == symbol.marketTypeCode }
            .filter { symbol: MarketSymbol -> DEFAULT_SYMBOL == symbol.symbol }
            .filter { symbol: MarketSymbol -> DEFAULT_INSTRUMENT_TYPE == symbol.instrumentType }
            .filter { symbol: MarketSymbol -> symbol.status == MarketSymbolStatus.TRADING }
            .map<String> { obj: MarketSymbol -> obj.listingId }
            .sorted(Comparator.naturalOrder<String?>())
            .findFirst()
            .orElse(null)
    }

    companion object {
        private const val DEFAULT_ASSET_CLASS = "crypto"
        private const val DEFAULT_EXCHANGE = "BINANCE"
        private const val DEFAULT_MARKET_TYPE = "USD_M_FUTURES"
        private const val DEFAULT_SYMBOL = "BTCUSDT"
        private const val DEFAULT_INSTRUMENT_TYPE = "perpetual_future"
    }
}
