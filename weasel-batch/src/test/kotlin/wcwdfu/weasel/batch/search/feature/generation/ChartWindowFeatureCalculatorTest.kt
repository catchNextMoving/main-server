package wcwdfu.weasel.batch.search.feature.generation

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

class ChartWindowFeatureCalculatorTest {
    private val calculator = ChartWindowFeatureCalculator()

    @Test
    fun calculateShouldCreateFourValuesPerCandle() {
        val row = calculator.calculate(
            ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"),
            "1h",
            12,
            "chart-window-v1",
            candles(12)
        )

        Assertions.assertThat(row.windowSize).isEqualTo(12)
        Assertions.assertThat(row.embeddingLiteral).startsWith("[").endsWith("]")
        Assertions.assertThat<String?>(
            row.embeddingLiteral!!.substring(1, row.embeddingLiteral.length - 1).split(",".toRegex())
                .dropLastWhile { it.isEmpty() }.toTypedArray()
        )
            .hasSize(48)
        Assertions.assertThat(row.priceChangePct).isGreaterThan(0.0)
        Assertions.assertThat(row.volatility).isGreaterThanOrEqualTo(0.0)
        Assertions.assertThat(row.volumeSpikeRatio).isGreaterThan(0.0)
    }

    @Test
    fun calculateShouldCreateExtendedWindowEmbeddingDimension() {
        val row = calculator.calculate(
            ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"),
            "1d",
            240,
            "chart-window-v1",
            candles(240)
        )

        Assertions.assertThat<String?>(
            row.embeddingLiteral!!.substring(1, row.embeddingLiteral.length - 1).split(",".toRegex())
                .dropLastWhile { it.isEmpty() }.toTypedArray()
        )
            .hasSize(960)
    }

    @Test
    fun calculateShouldUseNeutralPriceLevelWhenWindowHasFlatClosePrices() {
        val candles: MutableList<ChartWindowFeatureCandle> = ArrayList<ChartWindowFeatureCandle>()
        val start = Instant.parse("2024-01-01T00:00:00Z")
        for (i in 0..11) {
            candles.add(
                ChartWindowFeatureCandle(
                    start.plusSeconds(i * 3600L),
                    start.plusSeconds((i + 1) * 3600L - 1),
                    BigDecimal.valueOf(100),
                    BigDecimal.valueOf(101),
                    BigDecimal.valueOf(99),
                    BigDecimal.valueOf(100),
                    BigDecimal.valueOf(1000)
                )
            )
        }

        val row = calculator.calculate(
            ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT"),
            "1h",
            12,
            "chart-window-v1",
            candles
        )

        Assertions.assertThat(row.embeddingLiteral).startsWith("[0.5,")
        Assertions.assertThat(row.priceChangePct).isEqualTo(0.0)
        Assertions.assertThat(row.volatility).isEqualTo(0.0)
    }

    private fun candles(count: Int): MutableList<ChartWindowFeatureCandle> {
        val candles: MutableList<ChartWindowFeatureCandle> = ArrayList<ChartWindowFeatureCandle>()
        val start = Instant.parse("2024-01-01T00:00:00Z")
        for (i in 0..<count) {
            val open = BigDecimal.valueOf((100 + i).toLong())
            val close = BigDecimal.valueOf((101 + i).toLong())
            candles.add(
                ChartWindowFeatureCandle(
                    start.plusSeconds(i * 3600L),
                    start.plusSeconds((i + 1) * 3600L - 1),
                    open,
                    close.add(BigDecimal.ONE),
                    open.subtract(BigDecimal.ONE),
                    close,
                    BigDecimal.valueOf(1000 + i * 10L)
                )
            )
        }
        return candles
    }
}
