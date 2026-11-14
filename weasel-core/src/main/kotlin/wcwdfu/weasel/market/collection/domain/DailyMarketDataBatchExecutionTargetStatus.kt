package wcwdfu.weasel.market.collection.domain

enum class DailyMarketDataBatchExecutionTargetStatus {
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

    companion object {
        fun from(status: DailyMarketDataRunStatus): DailyMarketDataBatchExecutionTargetStatus {
            return valueOf(status.name)
        }
    }
}
