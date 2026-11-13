package wcwdfu.weasel.batch.binance.catalog.observation

import wcwdfu.weasel.batch.binance.catalog.BinanceSymbolInfo
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Instant

class BinanceSymbolCatalogObservation(
    val marketType: MarketType?,
    symbols: MutableList<BinanceSymbolInfo>?,
    val observedAt: Instant?
) {
    override fun equals(other: Any?): Boolean = this === other || other is BinanceSymbolCatalogObservation && this.marketType == other.marketType && this.symbols == other.symbols && this.observedAt == other.observedAt

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(marketType)
        result = 31 * result + java.util.Objects.hashCode(symbols)
        result = 31 * result + java.util.Objects.hashCode(observedAt)
        return result
    }

    val symbols: MutableList<BinanceSymbolInfo>?

    init {
        var symbols = symbols
        symbols = java.util.List.copyOf<BinanceSymbolInfo>(symbols)
        this.symbols = symbols
    }
}
