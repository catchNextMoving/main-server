package wcwdfu.weasel.market.datafile.domain

enum class MarketDataFileStatus {
    DISCOVERED,
    DOWNLOADED,
    IMPORTING,
    IMPORTED,
    FAILED,
    SKIPPED
}
