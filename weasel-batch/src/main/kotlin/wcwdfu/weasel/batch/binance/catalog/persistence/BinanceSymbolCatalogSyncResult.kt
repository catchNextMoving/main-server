package wcwdfu.weasel.batch.binance.catalog.persistence

import java.util.stream.Stream

class BinanceSymbolCatalogSyncResult @kotlin.jvm.JvmOverloads constructor(
    val observedSymbolCount: Int,
    val createdSymbolCount: Int,
    val updatedSymbolCount: Int,
    val statusChangedSymbolCount: Int,
    val missingSymbolCount: Int,
    val delistedByAbsenceCount: Int,
    lifecycleEvents: MutableList<BinanceSymbolLifecycleEventCandidate>? = mutableListOf<BinanceSymbolLifecycleEventCandidate>()
) {
    override fun equals(other: Any?): Boolean = this === other || other is BinanceSymbolCatalogSyncResult && this.observedSymbolCount == other.observedSymbolCount && this.createdSymbolCount == other.createdSymbolCount && this.updatedSymbolCount == other.updatedSymbolCount && this.statusChangedSymbolCount == other.statusChangedSymbolCount && this.missingSymbolCount == other.missingSymbolCount && this.delistedByAbsenceCount == other.delistedByAbsenceCount && this.lifecycleEvents == other.lifecycleEvents

    override fun hashCode(): Int {
        var result = 0
        result = 31 * result + java.util.Objects.hashCode(observedSymbolCount)
        result = 31 * result + java.util.Objects.hashCode(createdSymbolCount)
        result = 31 * result + java.util.Objects.hashCode(updatedSymbolCount)
        result = 31 * result + java.util.Objects.hashCode(statusChangedSymbolCount)
        result = 31 * result + java.util.Objects.hashCode(missingSymbolCount)
        result = 31 * result + java.util.Objects.hashCode(delistedByAbsenceCount)
        result = 31 * result + java.util.Objects.hashCode(lifecycleEvents)
        return result
    }

    fun plus(other: BinanceSymbolCatalogSyncResult): BinanceSymbolCatalogSyncResult {
        return BinanceSymbolCatalogSyncResult(
            observedSymbolCount + other.observedSymbolCount,
            createdSymbolCount + other.createdSymbolCount,
            updatedSymbolCount + other.updatedSymbolCount,
            statusChangedSymbolCount + other.statusChangedSymbolCount,
            missingSymbolCount + other.missingSymbolCount,
            delistedByAbsenceCount + other.delistedByAbsenceCount,
            Stream.concat<BinanceSymbolLifecycleEventCandidate?>(
                lifecycleEvents!!.stream(),
                other.lifecycleEvents!!.stream()
            ).toList()
        )
    }

    val lifecycleEvents: MutableList<BinanceSymbolLifecycleEventCandidate>?

    init {
        var lifecycleEvents = lifecycleEvents
        lifecycleEvents = java.util.List.copyOf<BinanceSymbolLifecycleEventCandidate>(lifecycleEvents)
        this.lifecycleEvents = lifecycleEvents
    }

    companion object {
        fun empty(): BinanceSymbolCatalogSyncResult { return BinanceSymbolCatalogSyncResult(0, 0, 0, 0, 0, 0) }
    }
}
