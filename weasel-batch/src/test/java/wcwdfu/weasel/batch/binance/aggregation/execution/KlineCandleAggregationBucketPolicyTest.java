package wcwdfu.weasel.batch.binance.aggregation.execution;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.candle.domain.KlineInterval;

class KlineCandleAggregationBucketPolicyTest {

    @Test
    void minuteAggregationShouldUseEpochBuckets() {
        assertThat(KlineCandleAggregationBucketPolicy.from(interval("5m", 5), interval("15m", 15)))
            .isEqualTo(KlineCandleAggregationBucketPolicy.EPOCH);
    }

    @Test
    void threeDayAggregationShouldUseSymbolFirstOpenBuckets() {
        assertThat(KlineCandleAggregationBucketPolicy.from(interval("1d", 1440), interval("3d", 4320)))
            .isEqualTo(KlineCandleAggregationBucketPolicy.SYMBOL_FIRST_SOURCE_OPEN);
    }

    @Test
    void weeklyAggregationShouldUseUtcMondayBuckets() {
        assertThat(KlineCandleAggregationBucketPolicy.from(interval("1d", 1440), interval("1w", 10080)))
            .isEqualTo(KlineCandleAggregationBucketPolicy.UTC_MONDAY);
    }

    private KlineInterval interval(String code, int durationMinutes) {
        return new KlineInterval(code, durationMinutes, true);
    }
}
