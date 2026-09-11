package wcwdfu.weasel.batch.binance.ingestion;



public record BinanceKlineIngestionResult(
    String sourceUrl,
    int parsedRowCount,
    int affectedRowCount
) {
}
