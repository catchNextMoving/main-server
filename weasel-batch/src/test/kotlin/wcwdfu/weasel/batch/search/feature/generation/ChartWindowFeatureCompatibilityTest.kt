package wcwdfu.weasel.batch.search.feature.generation

import java.util.ArrayList
import java.util.HexFormat
import java.util.Random

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.util.*

class ChartWindowFeatureCompatibilityTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun allSupportedWindowsRetainBaselineVectorAndStatisticsExactly() {
        val calculator = ChartWindowFeatureCalculator()
        val symbol = ChartWindowFeatureSymbol(1L, "BINANCE", "SPOT", "BTCUSDT")
        val digest = MessageDigest.getInstance("SHA-256")
        for (size in ChartWindowFeaturePolicy.SUPPORTED_WINDOW_SIZES) {
            for (scenario in 0..7) {
                val row = calculator.calculate(symbol, "1d", size, "chart-window-v1", candles(size, scenario))
                val canonical = row.javaClass.recordComponents.joinToString(", ", "ChartWindowFeatureRow[", "]") { "${it.name}=${it.accessor.invoke(row)}" }
                digest.update(canonical.toByteArray(StandardCharsets.UTF_8))
                digest.update('\n'.code.toByte())
            }
        }
        // Captured from develop 6d893c0 before the performance changes (88 deterministic inputs).
        Assertions.assertThat(HexFormat.of().formatHex(digest.digest()))
            .isEqualTo("33b3a1b72ffa8e5e68524d8af39995a8043e632b460f78395e9cc0b971b2ecad")
    }

    private fun candles(size: Int, scenario: Int): MutableList<ChartWindowFeatureCandle> {
        val random = Random(7931L + scenario)
        val start = Instant.parse("2024-01-01T00:00:00Z")
        val candles: MutableList<ChartWindowFeatureCandle> = ArrayList<ChartWindowFeatureCandle>()
        for (i in 0..<size) {
            var open = BigDecimal.valueOf(100 + random.nextDouble() * 30)
            val close = if (scenario == 0)
                BigDecimal.valueOf(100)
            else
                BigDecimal.valueOf(100 + random.nextDouble() * 30)
            var high = open.max(close).add(BigDecimal.valueOf(random.nextDouble()))
            var low = open.min(close).subtract(BigDecimal.valueOf(random.nextDouble()))
            val volume = when (scenario) {
                1 -> null
                2 -> BigDecimal.ZERO
                3 -> BigDecimal.valueOf(1e20 + random.nextDouble() * 1e15)
                4 -> BigDecimal.valueOf(random.nextDouble() * 1e-12)
                5 -> if (i == size - 1) BigDecimal.valueOf(1000000) else BigDecimal.ONE
                else -> if (i % 7 == 0) null else BigDecimal.valueOf(random.nextDouble() * 10000)
            }
            if (scenario == 6) {
                open = close
                low = open
                high = low
            }
            candles.add(
                ChartWindowFeatureCandle(
                    start.plusSeconds(i * 86400L),
                    start.plusSeconds((i + 1L) * 86400).minusMillis(1), open, high, low, close, volume
                )
            )
        }
        return candles
    }
}
