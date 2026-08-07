package wcwdfu.weasel.batch.search.feature;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class MultiScaleChartWindowResamplerTest {

    private final ChartWindowFeatureCalculator calculator = new ChartWindowFeatureCalculator();
    private final MultiScaleChartWindowResampler resampler = new MultiScaleChartWindowResampler();

    @Test
    void resampleShouldUpsampleToCommonResolution() {
        List<ChartWindowFeatureCandle> candles = sineCandles(48);
        List<ChartWindowFeaturePoint> source = calculator.featurePoints(candles);

        List<ChartWindowFeaturePoint> result = resampler.resample(candles, source, 96);

        assertThat(result).hasSize(96);
        assertThat(result.get(0)).isEqualTo(source.get(0));
        assertThat(result.get(95)).isEqualTo(source.get(47));
    }

    @Test
    void resampleShouldPreserveProminentTurningPointsAndExtremeWick() {
        List<ChartWindowFeatureCandle> candles = keyPointCandles();
        List<ChartWindowFeaturePoint> source = calculator.featurePoints(candles);

        List<ChartWindowFeaturePoint> result = resampler.resample(candles, source, 96);

        assertThat(result).hasSize(96);
        assertThat(result).contains(source.get(50), source.get(60), source.get(80));
    }

    @Test
    void resampleShouldKeepSameContinuousShapeCloseAcrossRawWindowSizes() {
        List<ChartWindowFeatureCandle> candles72 = sineCandles(72);
        List<ChartWindowFeatureCandle> candles144 = sineCandles(144);
        List<ChartWindowFeaturePoint> normalized72 = resampler.resample(
            candles72,
            calculator.featurePoints(candles72),
            96
        );
        List<ChartWindowFeaturePoint> normalized144 = resampler.resample(
            candles144,
            calculator.featurePoints(candles144),
            96
        );

        double meanSquaredDistance = 0.0;
        for (int index = 0; index < 96; index++) {
            meanSquaredDistance += normalized72.get(index).squaredDistance(normalized144.get(index));
        }
        meanSquaredDistance /= 96.0;

        assertThat(meanSquaredDistance).isLessThan(0.01);
    }

    private List<ChartWindowFeatureCandle> keyPointCandles() {
        List<ChartWindowFeatureCandle> candles = new ArrayList<>();
        for (int index = 0; index < 144; index++) {
            double close = 100.0;
            double open = 100.0;
            double high = 101.0;
            double low = 99.0;
            if (index == 50) {
                open = 145.0;
                close = 150.0;
                high = 151.0;
                low = 144.0;
            } else if (index == 60) {
                high = 210.0;
            } else if (index == 80) {
                open = 55.0;
                close = 50.0;
                high = 56.0;
                low = 49.0;
            }
            candles.add(candle(index, open, high, low, close));
        }
        return candles;
    }

    private List<ChartWindowFeatureCandle> sineCandles(int count) {
        List<ChartWindowFeatureCandle> candles = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            double phase = index / (double) (count - 1);
            double close = 100.0 + 20.0 * Math.sin(phase * Math.PI * 4.0);
            candles.add(candle(index, close - 0.5, close + 1.0, close - 1.0, close));
        }
        return candles;
    }

    private ChartWindowFeatureCandle candle(int index, double open, double high, double low, double close) {
        Instant openTime = Instant.parse("2024-01-01T00:00:00Z").plusSeconds(index * 3600L);
        return new ChartWindowFeatureCandle(
            openTime,
            openTime.plusSeconds(3599L),
            BigDecimal.valueOf(open),
            BigDecimal.valueOf(high),
            BigDecimal.valueOf(low),
            BigDecimal.valueOf(close),
            BigDecimal.valueOf(1000 + index)
        );
    }
}
