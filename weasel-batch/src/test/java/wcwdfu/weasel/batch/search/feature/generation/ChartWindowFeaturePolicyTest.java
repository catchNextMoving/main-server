package wcwdfu.weasel.batch.search.feature.generation;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ChartWindowFeaturePolicyTest {

    @Test
    void extendedWindowsShouldOnlySupportDailyOrHigherIntervals() {
        assertThat(ChartWindowFeaturePolicy.supports("1d", 240)).isTrue();
        assertThat(ChartWindowFeaturePolicy.supports("3d", 240)).isTrue();
        assertThat(ChartWindowFeaturePolicy.supports("1w", 240)).isTrue();
        assertThat(ChartWindowFeaturePolicy.supports("4h", 168)).isFalse();
        assertThat(ChartWindowFeaturePolicy.supports("30m", 168)).isFalse();
    }

    @Test
    void shortIntervalsShouldOnlySupportBtcAndEthSpotAndUsdMFutures() {
        assertThat(ChartWindowFeaturePolicy.supportsSymbol("5m", "SPOT", "BTCUSDT")).isTrue();
        assertThat(ChartWindowFeaturePolicy.supportsSymbol("15m", "USD_M_FUTURES", "ETHUSDT")).isTrue();
        assertThat(ChartWindowFeaturePolicy.supportsSymbol("30m", "SPOT", "BNBUSDT")).isFalse();
        assertThat(ChartWindowFeaturePolicy.supportsSymbol("5m", "COIN_M_FUTURES", "BTCUSDT")).isFalse();
    }
}
