package wcwdfu.weasel.tradingjournal.domain;

import java.math.BigDecimal;
import java.time.Instant;

public record TradingFill(
    long id,
    long marketSymbolId,
    String symbol,
    long tradeId,
    long orderId,
    long executedAtEpochMs,
    Instant executedAt,
    String side,
    String positionSide,
    BigDecimal price,
    BigDecimal quantity,
    BigDecimal quoteQuantity,
    BigDecimal commission,
    String commissionAsset,
    BigDecimal realizedPnl,
    boolean maker
) {
}
