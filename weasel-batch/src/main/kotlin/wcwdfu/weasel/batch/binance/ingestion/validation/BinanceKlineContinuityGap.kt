package wcwdfu.weasel.batch.binance.ingestion.validation

import java.time.Instant

@kotlin.jvm.JvmRecord
data class BinanceKlineContinuityGap(
    val expectedOpenTime: Instant?,
    val actualOpenTime: Instant?,
    val missingIntervalCount: Long
) {
    init {
        require(!(expectedOpenTime == null || actualOpenTime == null)) { "Gap open times must not be null." }
        require(actualOpenTime.isAfter(expectedOpenTime)) { "Gap actualOpenTime must be after expectedOpenTime." }
        require(missingIntervalCount >= 1) { "missingIntervalCount must be greater than zero." }
    }
}
