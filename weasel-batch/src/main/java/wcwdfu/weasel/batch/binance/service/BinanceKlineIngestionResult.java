package wcwdfu.weasel.batch.binance.service;

public record BinanceKlineIngestionResult(
    String sourceUrl,
    int parsedRowCount,
    int affectedRowCount
) {
}
