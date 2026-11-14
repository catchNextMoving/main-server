package wcwdfu.weasel.batch.binance.aggregation.execution

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.candle.domain.KlineInterval

class KlineCandleAggregationBucketPolicyTest {
    @Test
    fun minuteAggregationShouldUseEpochBuckets() {
        Assertions.assertThat<KlineCandleAggregationBucketPolicy?>(
            KlineCandleAggregationBucketPolicy.from(
                interval(
                    "5m",
                    5
                ), interval("15m", 15)
            )
        )
            .isEqualTo(KlineCandleAggregationBucketPolicy.EPOCH)
    }

    @Test
    fun threeDayAggregationShouldUseSymbolFirstOpenBuckets() {
        Assertions.assertThat<KlineCandleAggregationBucketPolicy?>(
            KlineCandleAggregationBucketPolicy.from(
                interval(
                    "1d",
                    1440
                ), interval("3d", 4320)
            )
        )
            .isEqualTo(KlineCandleAggregationBucketPolicy.SYMBOL_FIRST_SOURCE_OPEN)
    }

    @Test
    fun weeklyAggregationShouldUseUtcMondayBuckets() {
        Assertions.assertThat<KlineCandleAggregationBucketPolicy?>(
            KlineCandleAggregationBucketPolicy.from(
                interval(
                    "1d",
                    1440
                ), interval("1w", 10080)
            )
        )
            .isEqualTo(KlineCandleAggregationBucketPolicy.UTC_MONDAY)
    }

    private fun interval(code: String?, durationMinutes: Int): KlineInterval {
        return KlineInterval(code, durationMinutes, true)
    }
}
