package wcwdfu.weasel.tradingjournal.domain

import java.math.BigDecimal
import java.time.Instant

@kotlin.jvm.JvmRecord
data class TradingFill(
    val id: Long,
    val marketSymbolId: Long,
    val symbol: String?,
    val tradeId: Long,
    val orderId: Long,
    val executedAtEpochMs: Long,
    val executedAt: Instant?,
    val side: String?,
    val positionSide: String?,
    val price: BigDecimal?,
    val quantity: BigDecimal?,
    val quoteQuantity: BigDecimal?,
    val commission: BigDecimal?,
    val commissionAsset: String?,
    val realizedPnl: BigDecimal?,
    val maker: Boolean
)
