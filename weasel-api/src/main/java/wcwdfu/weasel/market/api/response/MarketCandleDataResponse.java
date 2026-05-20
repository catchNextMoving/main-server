package wcwdfu.weasel.market.api.response;

import java.math.BigDecimal;

public record MarketCandleDataResponse(
    long time,
    BigDecimal open,
    BigDecimal high,
    BigDecimal low,
    BigDecimal close,
    BigDecimal volume
) {
}
