package wcwdfu.weasel.market.service

import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketType

object MarketListings {
    private val QUOTE_SUFFIXES: MutableList<String> =
        mutableListOf<String>("USDT", "USDC", "BUSD", "BTC", "ETH", "BNB", "USD")

    fun listingId(symbol: MarketSymbol): String? { return symbol.listingId }

    fun market(marketType: MarketType): String {
        return when (marketType) {
            MarketType.SPOT -> "spot"
            MarketType.USD_M_FUTURES, MarketType.COIN_M_FUTURES -> "futures"
        }
    }

    fun displayName(symbol: MarketSymbol): String? {
        if (symbol.displayName != null
            && !symbol.displayName.equals(symbol.symbol, ignoreCase = true)
        ) { return symbol.displayName }
        if ("BINANCE" != symbol.exchangeCode) {
            return if (symbol.displayName == null) symbol.symbol else symbol.displayName
        }
        val symbolParts = symbolParts(symbol)
        val baseDisplay = if (symbolParts.quoteSymbol == null)
            symbol.symbol
        else
            symbolParts.baseSymbol + "/" + symbolParts.quoteSymbol
        return if (symbol.getMarketType() == MarketType.SPOT) baseDisplay else baseDisplay + " Perp"
    }

    fun symbolParts(symbol: MarketSymbol): SymbolParts {
        if (symbol.baseAsset != null && symbol.quoteAsset != null) {
            return SymbolParts(symbol.baseAsset, symbol.quoteAsset)
        }

        val token = symbol.symbol
        for (suffix in QUOTE_SUFFIXES) {
            if (token!!.endsWith(suffix) && token.length > suffix.length) {
                return SymbolParts(token.substring(0, token.length - suffix.length), suffix)
            }
        }
        return SymbolParts(token, null)
    }

    @kotlin.jvm.JvmRecord
    data class SymbolParts(
        val baseSymbol: String?,
        val quoteSymbol: String?
    )
}
