package wcwdfu.weasel.batch.binance.importing.pending;

public record BinancePendingIngestionResult(
    int selectedFileCount,
    int importedFileCount,
    int failedFileCount,
    int parsedRowCount,
    int affectedRowCount
) {
}
