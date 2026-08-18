package wcwdfu.weasel.batch.binance.discovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncResult;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolLifecycleEventCandidate;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class DailySymbolCatalogSynchronizationServiceTest {

    @Test
    void synchronizesCatalogThenRecordsEventsAgainstTheExplicitDailyRun() {
        BinanceSymbolCatalogSyncService catalogSyncService = mock(BinanceSymbolCatalogSyncService.class);
        DailyKlineSourceManifestService manifestService = mock(DailyKlineSourceManifestService.class);
        DailySymbolLifecycleEventRecorder eventRecorder = mock(DailySymbolLifecycleEventRecorder.class);
        DailySymbolCatalogSynchronizationService service = new DailySymbolCatalogSynchronizationService(
            catalogSyncService,
            manifestService,
            eventRecorder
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
        DailyMarketDataRun run = new DailyMarketDataRun(
            sourceRequest.targetDay(),
            sourceRequest.scopeKey(),
            3,
            6,
            3,
            3
        );
        when(catalogSyncService.synchronize(catalogRequest)).thenReturn(syncResult);
        when(manifestService.getOrCreate(sourceRequest)).thenReturn(run);

        BinanceSymbolCatalogSyncResult result = service.synchronize(catalogRequest, sourceRequest);

        assertThat(result).isSameAs(syncResult);
        InOrder ordered = inOrder(catalogSyncService, manifestService, eventRecorder);
        ordered.verify(catalogSyncService).synchronize(catalogRequest);
        ordered.verify(manifestService).getOrCreate(sourceRequest);
        ordered.verify(eventRecorder).record(run, List.of(candidate));
    }
}
