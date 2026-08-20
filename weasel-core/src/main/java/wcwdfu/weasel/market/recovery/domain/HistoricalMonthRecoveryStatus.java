package wcwdfu.weasel.market.recovery.domain;

public enum HistoricalMonthRecoveryStatus {
    PENDING,
    SOURCE_INCOMPLETE,
    INGESTING,
    AGGREGATING,
    GENERATING_FEATURES,
    COMPLETED,
    FAILED
}
