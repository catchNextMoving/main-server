package wcwdfu.weasel.admin.batch.api.request

import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualSymbolSelectionMode
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.LocalDate

@kotlin.jvm.JvmRecord
data class AdminManualDailyBatchRequest(
    val targetDay: LocalDate?,
    val marketTypes: MutableList<MarketType>?,
    val sourceIntervals: MutableList<String>?,
    val symbolSelectionMode: DailyMarketDataManualSymbolSelectionMode?,
    val symbols: MutableList<String>?,
    val reason: String?
)
