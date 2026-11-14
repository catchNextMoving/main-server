package wcwdfu.weasel.batch.binance.ingestion.validation

import wcwdfu.weasel.batch.binance.ingestion.parsing.ParsedKlineCandle
import java.time.Instant

class BinanceKlineValidationResult @kotlin.jvm.JvmOverloads constructor(
    candles: MutableList<ParsedKlineCandle>?,
    val deduplicatedRowCount: Int,
    duplicateOpenTimes: MutableList<Instant>?,
    continuityGaps: MutableList<BinanceKlineContinuityGap>? = mutableListOf<BinanceKlineContinuityGap>()
) {
    override fun equals(other: Any?): Boolean = this === other || other is BinanceKlineValidationResult && this.candles == other.candles && this.deduplicatedRowCount == other.deduplicatedRowCount && this.duplicateOpenTimes == other.duplicateOpenTimes && this.continuityGaps == other.continuityGaps

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(candles)
        result = 31 * result + java.util.Objects.hashCode(deduplicatedRowCount)
        result = 31 * result + java.util.Objects.hashCode(duplicateOpenTimes)
        result = 31 * result + java.util.Objects.hashCode(continuityGaps)
        return result
    }

    fun missingIntervalCount(): Long {
        return continuityGaps!!.stream()
            .mapToLong(BinanceKlineContinuityGap::missingIntervalCount)
            .sum()
    }

    val candles: MutableList<ParsedKlineCandle>?
    val duplicateOpenTimes: MutableList<Instant>?
    val continuityGaps: MutableList<BinanceKlineContinuityGap>?

    init {
        var candles = candles
        var duplicateOpenTimes = duplicateOpenTimes
        var continuityGaps = continuityGaps
        candles = java.util.List.copyOf<ParsedKlineCandle>(candles)
        duplicateOpenTimes = java.util.List.copyOf<Instant>(duplicateOpenTimes)
        continuityGaps = java.util.List.copyOf<BinanceKlineContinuityGap>(continuityGaps)
        require(deduplicatedRowCount >= 0) { "deduplicatedRowCount must not be negative." }
        require(deduplicatedRowCount == duplicateOpenTimes.size) { "deduplicatedRowCount must match duplicateOpenTimes size." }
        this.candles = candles
        this.duplicateOpenTimes = duplicateOpenTimes
        this.continuityGaps = continuityGaps
    }
}
