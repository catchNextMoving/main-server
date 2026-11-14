package wcwdfu.weasel.batch.search.feature.generation

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test

class ChartWindowFeaturePolicyTest {
    @Test
    fun extendedWindowsShouldOnlySupportDailyOrHigherIntervals() {
        Assertions.assertThat(ChartWindowFeaturePolicy.supports("1d", 240)).isTrue()
        Assertions.assertThat(ChartWindowFeaturePolicy.supports("3d", 240)).isTrue()
        Assertions.assertThat(ChartWindowFeaturePolicy.supports("1w", 240)).isTrue()
        Assertions.assertThat(ChartWindowFeaturePolicy.supports("4h", 168)).isFalse()
        Assertions.assertThat(ChartWindowFeaturePolicy.supports("30m", 168)).isFalse()
    }

    @Test
    fun shortIntervalsShouldOnlySupportBtcAndEthSpotAndUsdMFutures() {
        Assertions.assertThat(ChartWindowFeaturePolicy.supportsSymbol("5m", "SPOT", "BTCUSDT")).isTrue()
        Assertions.assertThat(ChartWindowFeaturePolicy.supportsSymbol("15m", "USD_M_FUTURES", "ETHUSDT")).isTrue()
        Assertions.assertThat(ChartWindowFeaturePolicy.supportsSymbol("30m", "SPOT", "BNBUSDT")).isFalse()
        Assertions.assertThat(ChartWindowFeaturePolicy.supportsSymbol("5m", "COIN_M_FUTURES", "BTCUSDT")).isFalse()
    }
}
