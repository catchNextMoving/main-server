package wcwdfu.weasel.batch.search.feature.generation;

import java.math.BigDecimal;
import java.time.Instant;

record ChartWindowFeatureCandle(
    Instant openTime,
    Instant closeTime,
    BigDecimal openPrice,
    BigDecimal highPrice,
    BigDecimal lowPrice,
    BigDecimal closePrice,
    BigDecimal quoteAssetVolume
) {
}
