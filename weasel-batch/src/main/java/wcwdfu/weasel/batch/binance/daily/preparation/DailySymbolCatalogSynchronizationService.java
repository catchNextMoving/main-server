package wcwdfu.weasel.batch.binance.daily.preparation;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogObservation;
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogObservationService;
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogSyncRequest;
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolCatalogSyncResult;
import wcwdfu.weasel.batch.binance.infra.lock.BinanceBatchAdvisoryLocks;
import wcwdfu.weasel.batch.binance.infra.lock.PostgresSessionAdvisoryLockManager;

@Service
@RequiredArgsConstructor
public class DailySymbolCatalogSynchronizationService {

    private final BinanceSymbolCatalogObservationService observationService;
    private final DailySymbolCatalogPersistenceService persistenceService;
    private final PostgresSessionAdvisoryLockManager advisoryLockManager;

    public BinanceSymbolCatalogSyncResult synchronize(
        BinanceSymbolCatalogSyncRequest catalogRequest,
        DailyKlineSourceCheckRequest sourceRequest
    ) {
        var lockHandle = advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.SYMBOL_CATALOG)
            .orElseThrow(() -> new IllegalStateException(
                "Binance symbol catalog synchronization skipped: ALREADY_RUNNING"
            ));
        try (lockHandle) {
            List<BinanceSymbolCatalogObservation> observations = observationService.observe(catalogRequest);
            return persistenceService.synchronize(catalogRequest, sourceRequest, observations);
        }
    }
}
