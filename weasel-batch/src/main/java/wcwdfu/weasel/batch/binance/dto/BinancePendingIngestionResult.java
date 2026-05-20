package wcwdfu.weasel.batch.binance.dto;

public record BinancePendingIngestionResult(
    int selectedFileCount,
    int importedFileCount,
    int failedFileCount,
    int parsedRowCount,
    int affectedRowCount
) {
}
