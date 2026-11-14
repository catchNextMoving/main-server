package wcwdfu.weasel.market.collection.domain

enum class DailyMarketDataRunStatus {
    PREPARING,
    WAITING_SOURCE,
    READY,
    SOURCE_NOT_READY,
    STALE,
    INGESTING,
    AGGREGATING,
    GENERATING_FEATURES,
    COMPLETED,
    FAILED,
    RETRY_EXHAUSTED
}
