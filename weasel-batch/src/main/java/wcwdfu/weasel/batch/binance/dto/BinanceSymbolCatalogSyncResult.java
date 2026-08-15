package wcwdfu.weasel.batch.binance.dto;

public record BinanceSymbolCatalogSyncResult(
    int observedSymbolCount,
    int createdSymbolCount,
    int updatedSymbolCount,
    int statusChangedSymbolCount,
    int missingSymbolCount,
    int delistedByAbsenceCount
) {

    public BinanceSymbolCatalogSyncResult plus(BinanceSymbolCatalogSyncResult other) {
        return new BinanceSymbolCatalogSyncResult(
            observedSymbolCount + other.observedSymbolCount,
            createdSymbolCount + other.createdSymbolCount,
            updatedSymbolCount + other.updatedSymbolCount,
            statusChangedSymbolCount + other.statusChangedSymbolCount,
            missingSymbolCount + other.missingSymbolCount,
            delistedByAbsenceCount + other.delistedByAbsenceCount
        );
    }

    public static BinanceSymbolCatalogSyncResult empty() {
        return new BinanceSymbolCatalogSyncResult(0, 0, 0, 0, 0, 0);
    }
}
