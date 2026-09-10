package wcwdfu.weasel.batch.search.feature.generation;

import java.math.BigDecimal;
import java.time.Instant;

record ChartWindowFeatureRow(
    long marketSymbolId,
    String exchange,
    String marketType,
    String symbol,
    String interval,
    int windowSize,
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
