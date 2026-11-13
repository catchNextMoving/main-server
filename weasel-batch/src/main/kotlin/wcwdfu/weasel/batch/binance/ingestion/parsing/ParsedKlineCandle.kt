package wcwdfu.weasel.batch.binance.ingestion.parsing

import wcwdfu.weasel.market.candle.domain.SourceTimeUnit
import java.math.BigDecimal
import java.time.Instant

@kotlin.jvm.JvmRecord
data class ParsedKlineCandle(
    val openTime: Instant?,
    val closeTime: Instant?,
    val sourceOpenTime: Long,
    val sourceCloseTime: Long,
    val sourceTimeUnit: SourceTimeUnit?,
    val openPrice: BigDecimal?,
    val highPrice: BigDecimal?,
    val lowPrice: BigDecimal?,
    val closePrice: BigDecimal?,
    val volume: BigDecimal?,
    val quoteAssetVolume: BigDecimal?,
    val tradeCount: Long?,
    val takerBuyBaseVolume: BigDecimal?,
    val takerBuyQuoteVolume: BigDecimal?
)
