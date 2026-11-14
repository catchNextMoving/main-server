package wcwdfu.weasel.batch.binance.recovery.execution

import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.YearMonth

@kotlin.jvm.JvmRecord
data class HistoricalMonthRecoveryTarget(
    val taskId: Long?,
    val marketSymbolId: Long?,
    val marketType: MarketType?,
    val symbol: String?,
    val targetMonth: YearMonth?,
    val stage: HistoricalMonthRecoveryStatus?
)
