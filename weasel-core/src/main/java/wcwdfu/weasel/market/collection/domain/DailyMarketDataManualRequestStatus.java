package wcwdfu.weasel.market.collection.domain;

public enum DailyMarketDataManualRequestStatus {
    QUEUED,
    LAUNCH_REQUESTED,
    LAUNCH_FAILED,
    WAITING_FOR_LOCK,
    RUNNING,
    COMPLETED,
    COMPLETED_WITH_WARNINGS,
    FAILED
}
