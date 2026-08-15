package wcwdfu.weasel.market.collection.domain;

public enum DailyMarketDataRunStatus {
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
