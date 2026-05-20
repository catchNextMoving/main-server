package wcwdfu.weasel.batch.binance.dto;

public record BinanceMonthlyDiscoveryResult(
    int scannedFileCount,
    int createdFileCount,
    int existingFileCount
) {
}
