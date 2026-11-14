package wcwdfu.weasel.market.collection.domain

enum class DailyMarketDataManualRequestStatus {
    QUEUED,
    LAUNCH_REQUESTED,
    LAUNCH_FAILED,
    WAITING_FOR_LOCK,
    RUNNING,
    COMPLETED,
    COMPLETED_WITH_WARNINGS,
    FAILED
}
