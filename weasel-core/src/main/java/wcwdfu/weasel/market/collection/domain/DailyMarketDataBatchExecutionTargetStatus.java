package wcwdfu.weasel.market.collection.domain;

public enum DailyMarketDataBatchExecutionTargetStatus {
    PLANNED,
    PROCESSING_TARGET,
    PREPARING,
    WAITING_SOURCE,
    SOURCE_NOT_READY,
    READY,
    INGESTING,
    AGGREGATING,
    GENERATING_FEATURES,
    COMPLETED,
    STALE,
    FAILED,
    RETRY_EXHAUSTED;

    public static DailyMarketDataBatchExecutionTargetStatus from(DailyMarketDataRunStatus status) {
        return valueOf(status.name());
    }
}
