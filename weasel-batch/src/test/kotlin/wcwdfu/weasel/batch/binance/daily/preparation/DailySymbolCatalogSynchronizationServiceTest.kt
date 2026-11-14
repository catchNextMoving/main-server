package wcwdfu.weasel.batch.binance.daily.preparation

import java.util.Optional

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.batch.binance.catalog.BinanceSymbolInfo
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogObservation
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogObservationService
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogSyncRequest
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolCatalogSyncResult
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolLifecycleEventCandidate
import wcwdfu.weasel.batch.binance.infra.lock.BinanceBatchAdvisoryLocks
import wcwdfu.weasel.batch.binance.infra.lock.PostgresSessionAdvisoryLockManager
import wcwdfu.weasel.batch.binance.infra.lock.PostgresSessionAdvisoryLockManager.LockHandle
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.*

class DailySymbolCatalogSynchronizationServiceTest {
    @Test
    fun observesCatalogBeforePassingItToTheTransactionalPersistenceService() {
        val observationService: BinanceSymbolCatalogObservationService =
            Mockito.mock<BinanceSymbolCatalogObservationService>(
                BinanceSymbolCatalogObservationService::class.java
            )
        val persistenceService: DailySymbolCatalogPersistenceService =
            Mockito.mock<DailySymbolCatalogPersistenceService>(
                DailySymbolCatalogPersistenceService::class.java
            )
        val advisoryLockManager: PostgresSessionAdvisoryLockManager = Mockito.mock<PostgresSessionAdvisoryLockManager>(
            PostgresSessionAdvisoryLockManager::class.java
        )
        val lockHandle: LockHandle = Mockito.mock<LockHandle>(
            LockHandle::class.java
        )
        val service = DailySymbolCatalogSynchronizationService(
            observationService,
            persistenceService,
            advisoryLockManager
        )
        val catalogRequest = BinanceSymbolCatalogSyncRequest(
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>("USDT"),
            3
        )
        val sourceRequest = DailyKlineSourceCheckRequest(
            LocalDate.of(2026, 8, 16),
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>(),
            mutableListOf<String>("USDT"),
            mutableListOf<String>("5m", "1h", "1d"),
            3,
            6,
            3,
            Duration.ofHours(4),
            12
        )
        val candidate = BinanceSymbolLifecycleEventCandidate(
            100L,
            DailyMarketDataSymbolLifecycleEventType.NEW,
            Instant.parse("2026-08-17T00:30:00Z"),
            null
        )
        val syncResult = BinanceSymbolCatalogSyncResult(
            1, 1, 0, 1, 0, 0, java.util.List.of<BinanceSymbolLifecycleEventCandidate>(candidate)
        )
        val observations = java.util.List.of<BinanceSymbolCatalogObservation>(
            BinanceSymbolCatalogObservation(
                MarketType.SPOT,
                mutableListOf<BinanceSymbolInfo>(),
                Instant.parse("2026-08-17T00:30:00Z")
            )
        )
        org.mockito.kotlin.whenever(observationService.observe(catalogRequest))
            .thenReturn(observations)
        org.mockito.kotlin.whenever(
            persistenceService.synchronize(
                catalogRequest,
                sourceRequest,
                observations
            )
        ).thenReturn(syncResult)
        org.mockito.kotlin.whenever(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.SYMBOL_CATALOG))
            .thenReturn(Optional.of<LockHandle>(lockHandle))

        val result = service.synchronize(catalogRequest, sourceRequest)

        Assertions.assertThat<BinanceSymbolCatalogSyncResult?>(result).isSameAs(syncResult)
        Mockito.verify<BinanceSymbolCatalogObservationService>(observationService).observe(catalogRequest)
        Mockito.verify<DailySymbolCatalogPersistenceService>(persistenceService)
            .synchronize(catalogRequest, sourceRequest, observations)
        Mockito.verify<LockHandle>(lockHandle).close()
    }

    @Test
    fun concurrentCatalogSynchronizationFailsBeforeCallingBinanceOrTheDatabase() {
        val observationService: BinanceSymbolCatalogObservationService? =
            Mockito.mock<BinanceSymbolCatalogObservationService>(
                BinanceSymbolCatalogObservationService::class.java
            )
        val persistenceService: DailySymbolCatalogPersistenceService? =
            Mockito.mock<DailySymbolCatalogPersistenceService>(
                DailySymbolCatalogPersistenceService::class.java
            )
        val advisoryLockManager: PostgresSessionAdvisoryLockManager = Mockito.mock<PostgresSessionAdvisoryLockManager>(
            PostgresSessionAdvisoryLockManager::class.java
        )
        val service = DailySymbolCatalogSynchronizationService(
            observationService!!,
            persistenceService!!,
            advisoryLockManager
        )
        val catalogRequest = BinanceSymbolCatalogSyncRequest(
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>("USDT"),
            3
        )
        val sourceRequest = DailyKlineSourceCheckRequest(
            LocalDate.of(2026, 8, 16),
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>(),
            mutableListOf<String>("USDT"),
            mutableListOf<String>("5m", "1h", "1d"),
            3,
            6,
            3,
            Duration.ofHours(4),
            12
        )
        org.mockito.kotlin.whenever(advisoryLockManager.tryAcquire(BinanceBatchAdvisoryLocks.SYMBOL_CATALOG))
            .thenReturn(Optional.empty<LockHandle>())

        Assertions.assertThatThrownBy(
            ThrowingCallable { service.synchronize(catalogRequest, sourceRequest) }
        )
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining("ALREADY_RUNNING")

        Mockito.verify<BinanceSymbolCatalogObservationService>(observationService, Mockito.never())
            .observe(catalogRequest)
        Mockito.verify<DailySymbolCatalogPersistenceService>(persistenceService, Mockito.never()).synchronize(
            org.mockito.kotlin.anyOrNull<BinanceSymbolCatalogSyncRequest>(),
            org.mockito.kotlin.anyOrNull<DailyKlineSourceCheckRequest>(),
            org.mockito.kotlin.anyOrNull<MutableList<BinanceSymbolCatalogObservation>>()
        )
    }
}
