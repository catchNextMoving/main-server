package wcwdfu.weasel.batch.binance.importing.discovery;

public record BinanceMonthlyDiscoveryResult(
    int scannedFileCount,
    int createdFileCount,
    int existingFileCount
) {
}
