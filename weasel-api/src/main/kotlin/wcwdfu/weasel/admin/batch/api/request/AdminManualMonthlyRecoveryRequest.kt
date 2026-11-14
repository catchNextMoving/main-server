package wcwdfu.weasel.admin.batch.api.request

import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode
import wcwdfu.weasel.market.symbol.domain.MarketType

@kotlin.jvm.JvmRecord
data class AdminManualMonthlyRecoveryRequest(
    val targetMonth: String?,
    val marketTypes: MutableList<MarketType>?,
    val symbolSelectionMode: DailyMarketDataManualSymbolSelectionMode?,
    val symbols: MutableList<String>?,
    val reason: String?
)
