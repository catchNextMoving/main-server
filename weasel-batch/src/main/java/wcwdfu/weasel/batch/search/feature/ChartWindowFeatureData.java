package wcwdfu.weasel.batch.search.feature;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

record ChartWindowFeatureData(
    List<ChartWindowFeaturePoint> points,
    Instant windowStartTime,
    Instant windowEndTime,
    double priceChangePct,
    double volatility,
    BigDecimal avgQuoteVolume,
    BigDecimal maxQuoteVolume,
    BigDecimal totalQuoteVolume,
    double volumeSpikeRatio,
    double volumeTrendSlope
) {
}
