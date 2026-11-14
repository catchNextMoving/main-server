package wcwdfu.weasel.market.api.response

import java.math.BigDecimal

@kotlin.jvm.JvmRecord
data class MarketCandleDataResponse(
    val time: Long,
    val open: BigDecimal?,
    val high: BigDecimal?,
    val low: BigDecimal?,
    val close: BigDecimal?,
    val volume: BigDecimal?
)
