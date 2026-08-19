package wcwdfu.weasel.admin.batch.service;

import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType;

public enum AdminSymbolLifecycleEventType {
    ALL,
    NEW,
    UNSUPPORTED_COMPLETED;

    public DailyMarketDataSymbolLifecycleEventType toDomainType() {
        return this == ALL
            ? null
            : DailyMarketDataSymbolLifecycleEventType.valueOf(name());
    }
}
