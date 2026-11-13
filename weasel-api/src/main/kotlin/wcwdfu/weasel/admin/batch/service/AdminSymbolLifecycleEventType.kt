package wcwdfu.weasel.admin.batch.service

import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType

enum class AdminSymbolLifecycleEventType {
    ALL,
    NEW,
    UNSUPPORTED_COMPLETED;

    fun toDomainType(): DailyMarketDataSymbolLifecycleEventType? {
        return if (this == AdminSymbolLifecycleEventType.ALL)
            null
        else
            DailyMarketDataSymbolLifecycleEventType.valueOf(name)
    }
}
