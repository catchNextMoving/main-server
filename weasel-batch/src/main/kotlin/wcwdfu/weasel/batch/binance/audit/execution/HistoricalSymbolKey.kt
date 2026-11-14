package wcwdfu.weasel.batch.binance.audit.execution

import wcwdfu.weasel.market.symbol.domain.MarketType

@kotlin.jvm.JvmRecord
data class HistoricalSymbolKey(val marketType: MarketType?, val symbol: String?)
