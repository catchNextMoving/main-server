package wcwdfu.weasel.batch.binance.daily.execution

import wcwdfu.weasel.market.symbol.domain.MarketType

@kotlin.jvm.JvmRecord
data class DailySymbolPipelineTarget(
    val symbolRunId: Long?,
    val marketType: MarketType?,
    val symbol: String?
)
