package wcwdfu.weasel.batch.binance.daily.preparation

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import wcwdfu.weasel.batch.binance.catalog.BinanceSymbolInfo
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogObservation
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogSyncRequest
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolCatalogSyncResult
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolCatalogWriter
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolLifecycleEventCandidate
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class DailySymbolCatalogPersistenceServiceTest {
    @Test
    fun persistsCatalogRunAndLifecycleEventsAsOneOrderedUnit() {
        val catalogWriter: BinanceSymbolCatalogWriter =
            Mockito.mock<BinanceSymbolCatalogWriter>(BinanceSymbolCatalogWriter::class.java)
        val manifestService: DailyKlineSourceManifestService =
            Mockito.mock<DailyKlineSourceManifestService>(DailyKlineSourceManifestService::class.java)
        val eventRecorder: DailySymbolLifecycleEventRecorder? =
            Mockito.mock<DailySymbolLifecycleEventRecorder>(DailySymbolLifecycleEventRecorder::class.java)
        val service = DailySymbolCatalogPersistenceService(
            catalogWriter,
            manifestService,
            eventRecorder!!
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
        val observedAt = Instant.parse("2026-08-17T00:30:00Z")
        val observation = BinanceSymbolCatalogObservation(
            MarketType.SPOT,
            mutableListOf<BinanceSymbolInfo>(),
            observedAt
        )
        val candidate = BinanceSymbolLifecycleEventCandidate(
            100L,
            DailyMarketDataSymbolLifecycleEventType.NEW,
            observedAt,
            null
        )
        val syncResult = BinanceSymbolCatalogSyncResult(
            1, 1, 0, 1, 0, 0, java.util.List.of<BinanceSymbolLifecycleEventCandidate>(candidate)
        )
        val run = DailyMarketDataRun(
            sourceRequest.targetDay,
            sourceRequest.scopeKey(),
            3,
            6,
            3,
            3
        )
        org.mockito.kotlin.whenever(
            catalogWriter.synchronize(
                MarketType.SPOT,
                mutableListOf<String>("USDT"),
                mutableListOf<BinanceSymbolInfo>(),
                observedAt,
                3
            )
        )
            .thenReturn(syncResult)
        org.mockito.kotlin.whenever(manifestService.getOrCreate(sourceRequest)).thenReturn(run)

        val result = service.synchronize(
            catalogRequest,
            sourceRequest,
            java.util.List.of<BinanceSymbolCatalogObservation>(observation)
        )

        Assertions.assertThat<BinanceSymbolCatalogSyncResult?>(result).isEqualTo(syncResult)
        val ordered = Mockito.inOrder(catalogWriter, manifestService, eventRecorder)
        ordered.verify<BinanceSymbolCatalogWriter?>(catalogWriter).synchronize(
            MarketType.SPOT,
            mutableListOf<String>("USDT"),
            mutableListOf<BinanceSymbolInfo>(),
            observedAt,
            3
        )
        ordered.verify<DailyKlineSourceManifestService?>(manifestService).getOrCreate(sourceRequest)
        ordered.verify<DailySymbolLifecycleEventRecorder?>(eventRecorder)
            .record(run, java.util.List.of<BinanceSymbolLifecycleEventCandidate>(candidate))
    }
}
