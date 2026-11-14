package wcwdfu.weasel.batch.binance.ingestion.validation

import org.springframework.stereotype.Component
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionRequest
import wcwdfu.weasel.batch.binance.ingestion.parsing.ParsedKlineCandle
import java.time.Duration
import java.time.Instant

@Component
class BinanceKlineCandleValidator {
    fun validate(
        request: BinanceKlineIngestionRequest,
        intervalDurationMinutes: Int,
        candles: MutableList<ParsedKlineCandle>
    ): BinanceKlineValidationResult {
        check(!candles.isEmpty()) { "Binance kline file contains no candle rows." }

        val periodStart = request.periodStartTime()
        val periodEnd = request.periodEndTime()
        val intervalDuration = Duration.ofMinutes(intervalDurationMinutes.toLong())

        val duplicateOpenTimes: MutableList<Instant> = ArrayList<Instant>()
        val continuityGaps: MutableList<BinanceKlineContinuityGap> = ArrayList<BinanceKlineContinuityGap>()
        val normalizedCandles = removeExactDuplicates(candles, duplicateOpenTimes)
        var previous: ParsedKlineCandle? = null
        for (candle in normalizedCandles) {
            check(!(candle.openTime!!.isBefore(periodStart) || !candle.openTime.isBefore(periodEnd))) { "Binance kline candle is outside the requested period. openTime=" + candle.openTime }
            check(
                !(!candle.closeTime!!.isAfter(candle.openTime)
                        || candle.closeTime.isAfter(candle.openTime.plus(intervalDuration)))
            ) { "Binance kline candle has an invalid close time. openTime=" + candle.openTime }
            if (previous != null) {
                val expectedOpenTime = previous.openTime!!.plus(intervalDuration)
                check(!candle.openTime.isBefore(expectedOpenTime)) {
                    ("Binance kline candles are out of order. expectedOpenTime="
                            + expectedOpenTime + ", actualOpenTime=" + candle.openTime)
                }
                if (candle.openTime.isAfter(expectedOpenTime)) {
                    val missingDuration = Duration.between(expectedOpenTime, candle.openTime)
                    val intervalNanos = intervalDuration.toNanos()
                    val missingNanos = missingDuration.toNanos()
                    check(missingNanos % intervalNanos == 0L) {
                        ("Binance kline candle open time is not aligned to the interval. expectedOpenTime="
                                + expectedOpenTime + ", actualOpenTime=" + candle.openTime)
                    }
                    continuityGaps.add(
                        BinanceKlineContinuityGap(
                            expectedOpenTime,
                            candle.openTime,
                            missingNanos / intervalNanos
                        )
                    )
                }
            }
            previous = candle
        }
        return BinanceKlineValidationResult(
            normalizedCandles,
            duplicateOpenTimes.size,
            duplicateOpenTimes,
            continuityGaps
        )
    }

    private fun removeExactDuplicates(
        candles: MutableList<ParsedKlineCandle>,
        duplicateOpenTimes: MutableList<Instant>
    ): MutableList<ParsedKlineCandle> {
        val candleByOpenTime: MutableMap<Instant, ParsedKlineCandle> = HashMap<Instant, ParsedKlineCandle>()
        val normalizedCandles: MutableList<ParsedKlineCandle> = ArrayList<ParsedKlineCandle>(candles.size)
        for (candle in candles) {
            val existing = candleByOpenTime.putIfAbsent(candle.openTime!!, candle)
            if (existing == null) {
                normalizedCandles.add(candle)
                continue
            }
            check(existing == candle) {
                ("Binance kline file contains conflicting rows for the same open time. openTime="
                        + candle.openTime)
            }
            duplicateOpenTimes.add(candle.openTime)
        }
        return normalizedCandles
    }
}
