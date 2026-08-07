package wcwdfu.weasel.batch.search.feature;

import java.math.BigDecimal;
import java.time.Instant;

record MultiScaleChartWindowFeatureRow(
    long marketSymbolId,
    String exchange,
    String marketType,
    String symbol,
    String interval,
    int rawWindowSize,
    int embeddingResolution,
    Instant windowStartTime,
    Instant windowEndTime,
    String featureVersion,
    String embeddingLiteral,
    double priceChangePct,
    double volatility,
    BigDecimal avgQuoteVolume,
    BigDecimal maxQuoteVolume,
    BigDecimal totalQuoteVolume,
    double volumeSpikeRatio,
    double volumeTrendSlope
) {
}
