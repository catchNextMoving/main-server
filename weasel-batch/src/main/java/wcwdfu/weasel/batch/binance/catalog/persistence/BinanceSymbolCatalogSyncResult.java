package wcwdfu.weasel.batch.binance.catalog.persistence;

import java.util.List;

public record BinanceSymbolCatalogSyncResult(
    int observedSymbolCount,
    int createdSymbolCount,
    int updatedSymbolCount,
    int statusChangedSymbolCount,
    int missingSymbolCount,
    int delistedByAbsenceCount,
    List<BinanceSymbolLifecycleEventCandidate> lifecycleEvents
) {

    public BinanceSymbolCatalogSyncResult {
        lifecycleEvents = List.copyOf(lifecycleEvents);
    }

    public BinanceSymbolCatalogSyncResult(
        int observedSymbolCount,
        int createdSymbolCount,
        int updatedSymbolCount,
        int statusChangedSymbolCount,
        int missingSymbolCount,
        int delistedByAbsenceCount
    ) {
        this(
            observedSymbolCount,
            createdSymbolCount,
            updatedSymbolCount,
            statusChangedSymbolCount,
            missingSymbolCount,
            delistedByAbsenceCount,
            List.of()
        );
    }

    public BinanceSymbolCatalogSyncResult plus(BinanceSymbolCatalogSyncResult other) {
        return new BinanceSymbolCatalogSyncResult(
            observedSymbolCount + other.observedSymbolCount,
            createdSymbolCount + other.createdSymbolCount,
            updatedSymbolCount + other.updatedSymbolCount,
            statusChangedSymbolCount + other.statusChangedSymbolCount,
            missingSymbolCount + other.missingSymbolCount,
            delistedByAbsenceCount + other.delistedByAbsenceCount,
            java.util.stream.Stream.concat(lifecycleEvents.stream(), other.lifecycleEvents.stream()).toList()
        );
    }

    public static BinanceSymbolCatalogSyncResult empty() {
        return new BinanceSymbolCatalogSyncResult(0, 0, 0, 0, 0, 0);
    }
}
