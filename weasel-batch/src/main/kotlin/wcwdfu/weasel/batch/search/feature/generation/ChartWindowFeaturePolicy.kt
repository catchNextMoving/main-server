package wcwdfu.weasel.batch.search.feature.generation

import java.time.Duration
import java.util.function.IntPredicate
import java.util.function.Supplier

object ChartWindowFeaturePolicy {
    val SUPPORTED_INTERVALS: MutableList<String> = mutableListOf<String>(
        "5m", "15m", "30m", "1h", "4h", "1d", "3d", "1w"
    )
    val SUPPORTED_WINDOW_SIZES: MutableList<Int> = mutableListOf<Int>(
        12, 24, 48, 72, 96, 120, 144, 168, 192, 216, 240
    )
    val DEFAULT_WINDOW_SIZES: MutableList<Int> = mutableListOf<Int>(
        12, 24, 48, 72, 96, 120, 144
    )

    private val SHORT_CRYPTO_INTERVALS: MutableSet<String> = mutableSetOf<String>("5m", "15m", "30m")
    private val DAILY_OR_HIGHER_INTERVALS: MutableSet<String> = mutableSetOf<String>("1d", "3d", "1w")
    private val SHORT_CRYPTO_SYMBOLS: MutableSet<String> = mutableSetOf<String>("BTCUSDT", "ETHUSDT")
    private val SHORT_CRYPTO_MARKET_TYPES: MutableSet<String> = mutableSetOf<String>("SPOT", "USD_M_FUTURES")
    private const val MAX_STANDARD_WINDOW_SIZE = 144

    fun supports(interval: String?, windowSize: Int): Boolean {
        if (!SUPPORTED_INTERVALS.contains(interval) || !SUPPORTED_WINDOW_SIZES.contains(windowSize)) return false
        return windowSize <= MAX_STANDARD_WINDOW_SIZE || DAILY_OR_HIGHER_INTERVALS.contains(interval)
    }

    fun supportsSymbol(interval: String?, marketType: String?, symbol: String?): Boolean {
        if (!SHORT_CRYPTO_INTERVALS.contains(interval)) return true
        return SHORT_CRYPTO_MARKET_TYPES.contains(marketType) && SHORT_CRYPTO_SYMBOLS.contains(symbol)
    }

    fun maxWindowSize(interval: String?, requestedWindowSizes: MutableList<Int>): Int {
        return requestedWindowSizes.stream()
            .mapToInt { obj: Int -> obj.toInt() }
            .filter(IntPredicate { windowSize: Int -> supports(interval, windowSize) })
            .max()
            .orElseThrow<IllegalArgumentException>(Supplier {
                IllegalArgumentException(
                    "No supported window-size for interval: " + interval
                )
            })
    }

    fun stride(windowSize: Int): Int {
        return when (windowSize) {
            12 -> 4
            24 -> 8
            48, 72, 96, 120, 144, 168, 192, 216, 240 -> 12
            else -> throw IllegalArgumentException("Unsupported window size: " + windowSize)
        }
    }

    fun intervalDuration(interval: String): Duration {
        return when (interval) {
            "5m" -> Duration.ofMinutes(5)
            "15m" -> Duration.ofMinutes(15)
            "30m" -> Duration.ofMinutes(30)
            "1h" -> Duration.ofHours(1)
            "4h" -> Duration.ofHours(4)
            "1d" -> Duration.ofDays(1)
            "3d" -> Duration.ofDays(3)
            "1w" -> Duration.ofDays(7)
            else -> throw IllegalArgumentException("Unsupported interval: " + interval)
        }
    }

    fun tableName(windowSize: Int): String {
        require(SUPPORTED_WINDOW_SIZES.contains(windowSize)) { "Unsupported window size: " + windowSize }
        return "chart_window_feature_fixed_" + windowSize
    }
}
