package wcwdfu.weasel.batch.search.feature.generation

import java.math.BigDecimal
import java.time.Instant

@kotlin.jvm.JvmRecord
data class ChartWindowFeatureCandle(
    val openTime: Instant?,
    val closeTime: Instant?,
    val openPrice: BigDecimal?,
    val highPrice: BigDecimal?,
    val lowPrice: BigDecimal?,
    val closePrice: BigDecimal?,
    val quoteAssetVolume: BigDecimal?
)
