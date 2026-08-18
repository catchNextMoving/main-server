package wcwdfu.weasel.batch.binance.discovery;

import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogObservation;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncResult;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.batch.binance.pipeline.BinanceBatchAdvisoryLocks;
import wcwdfu.weasel.batch.binance.pipeline.PostgresSessionAdvisoryLockManager;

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
