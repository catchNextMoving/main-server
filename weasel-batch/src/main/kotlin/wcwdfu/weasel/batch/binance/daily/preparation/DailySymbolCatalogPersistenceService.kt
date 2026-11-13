package wcwdfu.weasel.batch.binance.daily.preparation

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogObservation
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogSyncRequest
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolCatalogSyncResult
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolCatalogWriter

@Service
class DailySymbolCatalogPersistenceService(
    private val catalogWriter: BinanceSymbolCatalogWriter,
    private val manifestService: DailyKlineSourceManifestService,
    private val lifecycleEventRecorder: DailySymbolLifecycleEventRecorder
) {

    @Transactional
    fun synchronize(
        catalogRequest: BinanceSymbolCatalogSyncRequest,
        sourceRequest: DailyKlineSourceCheckRequest,
        observationsByMarket: MutableList<BinanceSymbolCatalogObservation>
    ): BinanceSymbolCatalogSyncResult {
        var total = BinanceSymbolCatalogSyncResult.empty()
        for (observation in observationsByMarket) {
            val result = catalogWriter.synchronize(
                observation.marketType!!,
                catalogRequest.quoteAssets!!,
                observation.symbols!!,
                observation.observedAt,
                catalogRequest.missingObservationThreshold
            )
            total = total.plus(result)
            log.info(
                "Synchronized Binance symbol catalog. marketType={}, quoteAssets={}, observedSymbolCount={}, createdSymbolCount={}, updatedSymbolCount={}, statusChangedSymbolCount={}, missingSymbolCount={}, delistedByAbsenceCount={}",
                observation.marketType,
                catalogRequest.quoteAssets,
                result.observedSymbolCount,
                result.createdSymbolCount,
                result.updatedSymbolCount,
                result.statusChangedSymbolCount,
                result.missingSymbolCount,
                result.delistedByAbsenceCount
            )
        }
        val run = manifestService.getOrCreate(sourceRequest)
        lifecycleEventRecorder.record(run, total.lifecycleEvents!!)
        return total
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(DailySymbolCatalogPersistenceService::class.java)
    }
}
