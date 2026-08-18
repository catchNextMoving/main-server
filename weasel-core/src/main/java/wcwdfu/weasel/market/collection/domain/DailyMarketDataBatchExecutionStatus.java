package wcwdfu.weasel.market.collection.domain;

import java.util.List;

public enum DailyMarketDataBatchExecutionStatus {
    UNKNOWN,
    STARTING,
    STARTED,
    STOPPING,
    STOPPED,
    FAILED,
    COMPLETED,
    ABANDONED;

    private static final List<DailyMarketDataBatchExecutionStatus> ACTIVE = List.of(
        STARTING,
        STARTED,
        STOPPING
    );

    public static List<DailyMarketDataBatchExecutionStatus> activeStatuses() {
        return ACTIVE;
    }
}
