package wcwdfu.weasel.market.collection.domain

enum class DailyMarketDataExpectedFileStatus {
    PENDING,
    MISSING_ZIP,
    MISSING_CHECKSUM,
    CHECK_ERROR,
    READY
}
