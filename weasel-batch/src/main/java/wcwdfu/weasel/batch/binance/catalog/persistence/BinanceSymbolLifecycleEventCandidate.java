package wcwdfu.weasel.batch.binance.catalog.persistence;

import java.time.Instant;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleReasonCode;

public record BinanceSymbolLifecycleEventCandidate(
    Long symbolId,
    DailyMarketDataSymbolLifecycleEventType eventType,
    Instant occurredAt,
    DailyMarketDataSymbolLifecycleReasonCode reasonCode
) {
}
