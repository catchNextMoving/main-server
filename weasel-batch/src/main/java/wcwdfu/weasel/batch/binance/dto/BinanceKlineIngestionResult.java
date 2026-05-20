package wcwdfu.weasel.batch.binance.dto;

public record BinanceKlineIngestionResult(
    String sourceUrl,
    int parsedRowCount,
    int affectedRowCount
) {
}
