package wcwdfu.weasel.market.collection.domain;

public enum DailyMarketDataExpectedFileStatus {
    PENDING,
    MISSING_ZIP,
    MISSING_CHECKSUM,
    CHECK_ERROR,
    READY
}
