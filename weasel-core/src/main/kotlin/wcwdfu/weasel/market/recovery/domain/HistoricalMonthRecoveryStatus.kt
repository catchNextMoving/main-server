package wcwdfu.weasel.market.recovery.domain

enum class HistoricalMonthRecoveryStatus {
    PENDING,
    SOURCE_INCOMPLETE,
    INGESTING,
    AGGREGATING,
    GENERATING_FEATURES,
    COMPLETED,
    FAILED
}
