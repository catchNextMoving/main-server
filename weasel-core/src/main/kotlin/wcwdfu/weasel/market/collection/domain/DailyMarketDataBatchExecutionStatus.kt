package wcwdfu.weasel.market.collection.domain

enum class DailyMarketDataBatchExecutionStatus {
    UNKNOWN,
    STARTING,
    STARTED,
    STOPPING,
    STOPPED,
    FAILED,
    COMPLETED,
    ABANDONED;

    companion object {
        private val ACTIVE: MutableList<DailyMarketDataBatchExecutionStatus> =
            java.util.List.of<DailyMarketDataBatchExecutionStatus>(
                DailyMarketDataBatchExecutionStatus.STARTING,
                DailyMarketDataBatchExecutionStatus.STARTED,
                DailyMarketDataBatchExecutionStatus.STOPPING
            )

        fun activeStatuses(): MutableList<DailyMarketDataBatchExecutionStatus> { return ACTIVE }
    }
}
