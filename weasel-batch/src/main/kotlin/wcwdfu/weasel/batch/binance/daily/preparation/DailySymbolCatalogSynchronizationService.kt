package wcwdfu.weasel.batch.binance.daily.preparation

import org.springframework.stereotype.Service
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogObservationService
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogSyncRequest
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolCatalogSyncResult
import wcwdfu.weasel.batch.binance.infra.lock.BinanceBatchAdvisoryLocks
import wcwdfu.weasel.batch.binance.infra.lock.PostgresSessionAdvisoryLockManager
import java.util.function.Supplier

@Service
class DailySymbolCatalogSynchronizationService(
    private val observationService: BinanceSymbolCatalogObservationService,
    private val persistenceService: DailySymbolCatalogPersistenceService,
    private val advisoryLockManager: PostgresSessionAdvisoryLockManager
) {

    fun synchronize(
        catalogRequest: BinanceSymbolCatalogSyncRequest,
        sourceRequest: DailyKlineSourceCheckRequest?
    ): BinanceSymbolCatalogSyncResult? {
        val lockHandle = advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.SYMBOL_CATALOG)
            .orElseThrow<IllegalStateException>(Supplier {
                IllegalStateException(
                    "Binance symbol catalog synchronization skipped: ALREADY_RUNNING"
                )
            })
        lockHandle.use {
            val observations = observationService.observe(catalogRequest)
            return persistenceService.synchronize(catalogRequest, sourceRequest!!, observations!!)
        }
    }
}
