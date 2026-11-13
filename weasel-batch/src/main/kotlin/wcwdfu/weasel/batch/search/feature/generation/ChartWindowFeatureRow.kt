package wcwdfu.weasel.batch.search.feature.generation

import java.math.BigDecimal
import java.time.Instant

@kotlin.jvm.JvmRecord
data class ChartWindowFeatureRow(
    val marketSymbolId: Long,
    val exchange: String?,
    val marketType: String?,
    val symbol: String?,
    val interval: String?,
    val windowSize: Int,
    val windowStartTime: Instant?,
    val windowEndTime: Instant?,
    val featureVersion: String?,
    val embeddingLiteral: String?,
    val priceChangePct: Double,
    val volatility: Double,
    val avgQuoteVolume: BigDecimal?,
    val maxQuoteVolume: BigDecimal?,
    val totalQuoteVolume: BigDecimal?,
    val volumeSpikeRatio: Double,
    val volumeTrendSlope: Double
)
