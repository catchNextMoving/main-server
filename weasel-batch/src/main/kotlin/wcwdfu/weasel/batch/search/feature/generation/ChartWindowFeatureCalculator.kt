package wcwdfu.weasel.batch.search.feature.generation

import kotlin.math.sqrt
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.max
import java.util.ArrayList
import java.util.StringJoiner

import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.math.MathContext
import java.util.*

@Component
class ChartWindowFeatureCalculator {
    fun calculate(
        symbol: ChartWindowFeatureSymbol,
        interval: String?,
        windowSize: Int,
        featureVersion: String?,
        candles: MutableList<ChartWindowFeatureCandle>
    ): ChartWindowFeatureRow {
        require(candles.size == windowSize) { "candle count must match window size." }

        val logCloses = candles.stream()
            .map<Double> { candle: ChartWindowFeatureCandle -> ln(toPositiveDouble(candle.closePrice!!)) }
            .toList()
        val minLogClose = logCloses.stream().mapToDouble { obj: Double -> obj.toDouble() }.min().orElse(0.0)
        val maxLogClose = logCloses.stream().mapToDouble { obj: Double -> obj.toDouble() }.max().orElse(0.0)
        val logCloseRange = maxLogClose - minLogClose

        val embedding: MutableList<Double> = ArrayList<Double>(windowSize * 4)
        for (i in candles.indices) {
            val candle = candles.get(i)
            val priceLevel = if (logCloseRange == 0.0) 0.5 else (logCloses.get(i)!! - minLogClose) / logCloseRange
            val shape = candleShape(candle)
            embedding.add(finite(priceLevel))
            embedding.add(finite(shape.signedBodyRatio))
            embedding.add(finite(shape.upperWickRatio))
            embedding.add(finite(shape.lowerWickRatio))
        }

        val first = candles.get(0)
        val last = candles.get(candles.size - 1)
        val firstClose = positive(first.closePrice!!)
        val lastClose = positive(last.closePrice!!)
        val priceChangePct = lastClose.subtract(firstClose)
            .divide(firstClose, MathContext.DECIMAL64)
            .toDouble()
        val volume = volumeStatistics(candles)

        return ChartWindowFeatureRow(
            symbol.id,
            symbol.exchange,
            symbol.marketType,
            symbol.symbol,
            interval,
            windowSize,
            first.openTime,
            last.closeTime,
            featureVersion,
            vectorLiteral(embedding),
            finite(priceChangePct),
            volatility(logCloses),
            volume.average,
            volume.maximum,
            volume.total,
            volumeSpikeRatio(volume),
            volumeTrendSlope(candles, volume.average!!.toDouble())
        )
    }

    private fun candleShape(candle: ChartWindowFeatureCandle): CandleShape {
        val open = candle.openPrice!!.toDouble()
        val high = candle.highPrice!!.toDouble()
        val low = candle.lowPrice!!.toDouble()
        val close = candle.closePrice!!.toDouble()
        val range = high - low
        if (range <= 0.0) return CandleShape(0.0, 0.0, 0.0)
        val signedBodyRatio = (close - open) / range
        val upperWickRatio: Double = (high - max(open, close)) / range
        val lowerWickRatio: Double = (min(open, close) - low) / range
        return CandleShape(
            finite(signedBodyRatio),
            finite(upperWickRatio),
            finite(lowerWickRatio)
        )
    }

    private fun volatility(logCloses: MutableList<Double>): Double {
        if (logCloses.size < 2) return 0.0
        val returns: MutableList<Double> = ArrayList<Double>(logCloses.size - 1)
        for (i in 1..<logCloses.size) returns.add(logCloses.get(i) - logCloses.get(i - 1))
        val mean = returns.stream().mapToDouble { obj: Double -> obj.toDouble() }.average().orElse(0.0)
        val variance = returns.stream()
            .mapToDouble { value: Double ->
                val delta = value - mean
                delta * delta
            }
            .average()
            .orElse(0.0)
        return finite(sqrt(variance))
    }

    private fun volumeStatistics(candles: MutableList<ChartWindowFeatureCandle>): VolumeStatistics {
        var total = BigDecimal.ZERO
        var maximum = quoteVolume(candles.first())
        for (candle in candles) {
            val value = quoteVolume(candle)
            total = total.add(value)
            if (value.compareTo(maximum) > 0) maximum = value
        }
        return VolumeStatistics(
            total, maximum,
            total.divide(BigDecimal.valueOf(candles.size.toLong()), MathContext.DECIMAL64)
        )
    }

    private fun volumeSpikeRatio(volume: VolumeStatistics): Double {
        val avg = volume.average!!.toDouble()
        if (avg <= 0.0) return 0.0
        return finite(volume.maximum!!.toDouble() / avg)
    }

    private fun volumeTrendSlope(candles: MutableList<ChartWindowFeatureCandle>, avg: Double): Double {
        if (candles.size < 2) return 0.0
        if (avg <= 0.0) return 0.0
        val xMean = (candles.size - 1) / 2.0
        val yMean = candles.stream()
            .mapToDouble { candle: ChartWindowFeatureCandle -> quoteVolume(candle).toDouble() / avg }
            .average()
            .orElse(0.0)
        var numerator = 0.0
        var denominator = 0.0
        for (i in candles.indices) {
            val xDelta: Double = i - xMean
            val yDelta = quoteVolume(candles.get(i)).toDouble() / avg - yMean
            numerator += xDelta * yDelta
            denominator += xDelta * xDelta
        }
        if (denominator == 0.0) return 0.0
        return finite(numerator / denominator)
    }

    private fun quoteVolume(candle: ChartWindowFeatureCandle): BigDecimal {
        return if (candle.quoteAssetVolume == null) BigDecimal.ZERO else candle.quoteAssetVolume
    }

    private fun vectorLiteral(values: MutableList<Double>): String? {
        val joiner = StringJoiner(",", "[", "]")
        for (value in values) joiner.add(finite(value).toString())
        return joiner.toString()
    }

    private fun toPositiveDouble(value: BigDecimal): Double { return positive(value).toDouble() }

    private fun positive(value: BigDecimal): BigDecimal {
        require(value.compareTo(BigDecimal.ZERO) > 0) { "price must be positive." }
        return value
    }

    private fun finite(value: Double): Double {
        if (value.isFinite()) return value
        return 0.0
    }

    @kotlin.jvm.JvmRecord
    private data class CandleShape(
        val signedBodyRatio: kotlin.Double,
        val upperWickRatio: kotlin.Double,
        val lowerWickRatio: kotlin.Double
    )

    @kotlin.jvm.JvmRecord
    private data class VolumeStatistics(val total: BigDecimal?, val maximum: BigDecimal?, val average: BigDecimal?)
}
