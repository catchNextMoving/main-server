package wcwdfu.weasel.batch.search.feature;

import java.util.List;
import org.springframework.stereotype.Component;

@Component
class MultiScaleChartWindowFeatureCalculator {

    private final ChartWindowFeatureCalculator baseCalculator;
    private final MultiScaleChartWindowResampler resampler;

    MultiScaleChartWindowFeatureCalculator(
        ChartWindowFeatureCalculator baseCalculator,
        MultiScaleChartWindowResampler resampler
    ) {
        this.baseCalculator = baseCalculator;
        this.resampler = resampler;
    }

    MultiScaleChartWindowFeatureRow calculate(
        ChartWindowFeatureSymbol symbol,
        String interval,
        int rawWindowSize,
        int embeddingResolution,
        String featureVersion,
        List<ChartWindowFeatureCandle> candles
    ) {
        if (candles.size() != rawWindowSize) {
            throw new IllegalArgumentException("candle count must match raw window size.");
        }
        ChartWindowFeatureData rawFeature = baseCalculator.calculateData(candles);
        List<ChartWindowFeaturePoint> resampled = resampler.resample(
            candles,
            rawFeature.points(),
            embeddingResolution
        );
        return new MultiScaleChartWindowFeatureRow(
            symbol.id(),
            symbol.exchange(),
            symbol.marketType(),
            symbol.symbol(),
            interval,
            rawWindowSize,
            embeddingResolution,
            rawFeature.windowStartTime(),
            rawFeature.windowEndTime(),
            featureVersion,
            baseCalculator.vectorLiteral(resampled),
            rawFeature.priceChangePct(),
            rawFeature.volatility(),
            rawFeature.avgQuoteVolume(),
            rawFeature.maxQuoteVolume(),
            rawFeature.totalQuoteVolume(),
            rawFeature.volumeSpikeRatio(),
            rawFeature.volumeTrendSlope()
        );
    }
}
