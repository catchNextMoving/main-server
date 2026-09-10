package wcwdfu.weasel.batch.binance.ingestion.parsing;

import java.math.BigDecimal;
import java.time.Instant;
import wcwdfu.weasel.market.candle.domain.SourceTimeUnit;

public record ParsedKlineCandle(
    Instant openTime,
    Instant closeTime,
    long sourceOpenTime,
    long sourceCloseTime,
    SourceTimeUnit sourceTimeUnit,
    BigDecimal openPrice,
    BigDecimal highPrice,
    BigDecimal lowPrice,
    BigDecimal closePrice,
    BigDecimal volume,
    BigDecimal quoteAssetVolume,
    Long tradeCount,
    BigDecimal takerBuyBaseVolume,
    BigDecimal takerBuyQuoteVolume
) {
}
