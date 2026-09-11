package wcwdfu.weasel.batch.binance.daily.preparation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogObservation;
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogObservationService;
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogSyncRequest;
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolCatalogSyncResult;
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolLifecycleEventCandidate;
import wcwdfu.weasel.batch.binance.infra.lock.BinanceBatchAdvisoryLocks;
import wcwdfu.weasel.batch.binance.infra.lock.PostgresSessionAdvisoryLockManager;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class DailySymbolCatalogSynchronizationServiceTest {

    @Test
    void observesCatalogBeforePassingItToTheTransactionalPersistenceService() {
        BinanceSymbolCatalogObservationService observationService = mock(
            BinanceSymbolCatalogObservationService.class
        );
        DailySymbolCatalogPersistenceService persistenceService = mock(
            DailySymbolCatalogPersistenceService.class
        );
        PostgresSessionAdvisoryLockManager advisoryLockManager = mock(
            PostgresSessionAdvisoryLockManager.class
        );
        PostgresSessionAdvisoryLockManager.LockHandle lockHandle = mock(
            PostgresSessionAdvisoryLockManager.LockHandle.class
        );
        DailySymbolCatalogSynchronizationService service = new DailySymbolCatalogSynchronizationService(
            observationService,
            persistenceService,
            advisoryLockManager
        );
        BinanceSymbolCatalogSyncRequest catalogRequest = new BinanceSymbolCatalogSyncRequest(
            List.of(MarketType.SPOT),
            List.of("USDT"),
            3
        );
        DailyKlineSourceCheckRequest sourceRequest = new DailyKlineSourceCheckRequest(
            LocalDate.of(2026, 8, 16),
            List.of(MarketType.SPOT),
            List.of(),
            List.of("USDT"),
            List.of("5m", "1h", "1d"),
            3,
            6,
            3,
            Duration.ofHours(4),
            12
        );
        BinanceSymbolLifecycleEventCandidate candidate = new BinanceSymbolLifecycleEventCandidate(
            100L,
            DailyMarketDataSymbolLifecycleEventType.NEW,
            Instant.parse("2026-08-17T00:30:00Z"),
            null
        );
        BinanceSymbolCatalogSyncResult syncResult = new BinanceSymbolCatalogSyncResult(
            1, 1, 0, 1, 0, 0, List.of(candidate)
        );
        List<BinanceSymbolCatalogObservation> observations = List.of(
            new BinanceSymbolCatalogObservation(
                MarketType.SPOT,
                List.of(),
                Instant.parse("2026-08-17T00:30:00Z")
            )
        );
        when(observationService.observe(catalogRequest)).thenReturn(observations);
        when(persistenceService.synchronize(catalogRequest, sourceRequest, observations)).thenReturn(syncResult);
        when(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.SYMBOL_CATALOG))
            .thenReturn(Optional.of(lockHandle));

        BinanceSymbolCatalogSyncResult result = service.synchronize(catalogRequest, sourceRequest);

        assertThat(result).isSameAs(syncResult);
        verify(observationService).observe(catalogRequest);
        verify(persistenceService).synchronize(catalogRequest, sourceRequest, observations);
        verify(lockHandle).close();
    }

    @Test
    void concurrentCatalogSynchronizationFailsBeforeCallingBinanceOrTheDatabase() {
        BinanceSymbolCatalogObservationService observationService = mock(
            BinanceSymbolCatalogObservationService.class
        );
        DailySymbolCatalogPersistenceService persistenceService = mock(
            DailySymbolCatalogPersistenceService.class
        );
        PostgresSessionAdvisoryLockManager advisoryLockManager = mock(
            PostgresSessionAdvisoryLockManager.class
        );
        DailySymbolCatalogSynchronizationService service = new DailySymbolCatalogSynchronizationService(
            observationService,
            persistenceService,
            advisoryLockManager
        );
        BinanceSymbolCatalogSyncRequest catalogRequest = new BinanceSymbolCatalogSyncRequest(
            List.of(MarketType.SPOT),
            List.of("USDT"),
            3
        );
        DailyKlineSourceCheckRequest sourceRequest = new DailyKlineSourceCheckRequest(
            LocalDate.of(2026, 8, 16),
            List.of(MarketType.SPOT),
            List.of(),
            List.of("USDT"),
            List.of("5m", "1h", "1d"),
            3,
            6,
            3,
            Duration.ofHours(4),
            12
        );
        when(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.SYMBOL_CATALOG))
            .thenReturn(Optional.empty());

        org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> service.synchronize(catalogRequest, sourceRequest)
        )
            .isInstanceOf(IllegalStateException.class)
            .hasMessageContaining("ALREADY_RUNNING");

        verify(observationService, never()).observe(catalogRequest);
        verify(persistenceService, never()).synchronize(
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any(),
            org.mockito.ArgumentMatchers.any()
        );
    }
}
