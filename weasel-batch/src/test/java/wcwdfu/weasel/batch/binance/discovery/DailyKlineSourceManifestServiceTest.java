package wcwdfu.weasel.batch.binance.discovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.batch.binance.dto.DailySymbolSelectionMode;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataUrlBuilder;
import wcwdfu.weasel.batch.binance.ingestion.BinanceMarketSymbolResolver;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;

class DailyKlineSourceManifestServiceTest {

    @Test
    @SuppressWarnings("unchecked")
    void getOrCreateFreezesEverySymbolAndIntervalIntoManifest() {
        DailyMarketDataRunRepository runRepository = mock(DailyMarketDataRunRepository.class);
        DailyMarketDataExpectedFileRepository fileRepository = mock(DailyMarketDataExpectedFileRepository.class);
        DailyMarketDataSymbolRunRepository symbolRunRepository = mock(DailyMarketDataSymbolRunRepository.class);
        MarketSymbolRepository symbolRepository = mock(MarketSymbolRepository.class);
        DailyKlineSourceManifestService service = new DailyKlineSourceManifestService(
            runRepository,
            fileRepository,
            symbolRunRepository,
            symbolRepository,
            mock(BinanceMarketSymbolResolver.class),
            new BinancePublicDataUrlBuilder()
        );
        DailyKlineSourceCheckRequest request = request();
        when(runRepository.findByTargetDayAndScopeKey(request.targetDay(), request.scopeKey()))
            .thenReturn(Optional.empty());
        when(symbolRepository.findDailyCollectionCandidates(any(), any(), anyBoolean(), any(), any(), any()))
            .thenReturn(List.of(symbol(MarketType.SPOT, "BTCUSDT"), symbol(MarketType.USD_M_FUTURES, "ETHUSDT")));
        when(runRepository.saveAndFlush(any(DailyMarketDataRun.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(symbolRunRepository.saveAllAndFlush(anyList()))
            .thenAnswer(invocation -> invocation.getArgument(0));

        DailyMarketDataRun run = service.getOrCreate(request);

        assertThat(run.getExpectedFileCount()).isEqualTo(6);
        ArgumentCaptor<List<DailyMarketDataExpectedFile>> filesCaptor = ArgumentCaptor.forClass(List.class);
        verify(fileRepository).saveAll(filesCaptor.capture());
        assertThat(filesCaptor.getValue()).hasSize(6);
        assertThat(filesCaptor.getValue())
            .extracting(DailyMarketDataExpectedFile::getSourceUrl)
            .contains(
                "https://data.binance.vision/data/spot/daily/klines/BTCUSDT/5m/BTCUSDT-5m-2026-08-13.zip",
                "https://data.binance.vision/data/futures/um/daily/klines/ETHUSDT/1d/ETHUSDT-1d-2026-08-13.zip"
            );
        verify(symbolRepository).findDailyCollectionCandidates(
            any(),
            eq(List.of("BTCUSDT", "ETHUSDT")),
            eq(false),
            any(),
            any(),
            any()
        );
    }

    @Test
    @SuppressWarnings("unchecked")
    void getOrCreateExcludesSymbolsListedAfterTargetDay() {
        DailyMarketDataRunRepository runRepository = mock(DailyMarketDataRunRepository.class);
        DailyMarketDataExpectedFileRepository fileRepository = mock(DailyMarketDataExpectedFileRepository.class);
        DailyMarketDataSymbolRunRepository symbolRunRepository = mock(DailyMarketDataSymbolRunRepository.class);
        MarketSymbolRepository symbolRepository = mock(MarketSymbolRepository.class);
        DailyKlineSourceManifestService service = new DailyKlineSourceManifestService(
            runRepository,
            fileRepository,
            symbolRunRepository,
            symbolRepository,
            mock(BinanceMarketSymbolResolver.class),
            new BinancePublicDataUrlBuilder()
        );
        DailyKlineSourceCheckRequest request = request();
        MarketSymbol existingSpot = symbol(MarketType.SPOT, "BTCUSDT");
        MarketSymbol newSpot = symbol(MarketType.SPOT, "NEWSPOTUSDT");
        MarketSymbol existingFutures = symbol(MarketType.USD_M_FUTURES, "ETHUSDT");
        MarketSymbol newFutures = symbol(MarketType.USD_M_FUTURES, "NEWFUTURESUSDT");
        ReflectionTestUtils.setField(existingSpot, "firstSeenAt", Instant.parse("2026-08-01T00:00:00Z"));
        ReflectionTestUtils.setField(newSpot, "firstSeenAt", Instant.parse("2026-08-14T00:00:00Z"));
        ReflectionTestUtils.setField(existingFutures, "firstSeenAt", Instant.parse("2026-08-14T00:00:00Z"));
        ReflectionTestUtils.setField(existingFutures, "providerListedAt", Instant.parse("2026-08-01T00:00:00Z"));
        ReflectionTestUtils.setField(newFutures, "firstSeenAt", Instant.parse("2026-08-01T00:00:00Z"));
        ReflectionTestUtils.setField(newFutures, "providerListedAt", Instant.parse("2026-08-14T00:00:00Z"));
        when(runRepository.findByTargetDayAndScopeKey(request.targetDay(), request.scopeKey()))
            .thenReturn(Optional.empty());
        when(symbolRepository.findBinanceCatalogObservationStartedAt(MarketType.SPOT.name()))
            .thenReturn(Optional.of(Instant.parse("2026-08-01T00:00:00Z")));
        when(symbolRepository.findBinanceCatalogObservationStartedAt(MarketType.USD_M_FUTURES.name()))
            .thenReturn(Optional.of(Instant.parse("2026-08-01T00:00:00Z")));
        when(symbolRepository.findDailyCollectionCandidates(any(), any(), anyBoolean(), any(), any(), any()))
            .thenReturn(List.of(existingSpot, newSpot, existingFutures, newFutures));
        when(runRepository.saveAndFlush(any(DailyMarketDataRun.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(symbolRunRepository.saveAllAndFlush(anyList()))
            .thenAnswer(invocation -> invocation.getArgument(0));

        DailyMarketDataRun run = service.getOrCreate(request);

        assertThat(run.getExpectedFileCount()).isEqualTo(6);
        ArgumentCaptor<List<DailyMarketDataExpectedFile>> filesCaptor = ArgumentCaptor.forClass(List.class);
        verify(fileRepository).saveAll(filesCaptor.capture());
        assertThat(filesCaptor.getValue())
            .extracting(file -> file.getMarketSymbol().getSymbol())
            .containsOnly("BTCUSDT", "ETHUSDT");
    }

    @Test
    @SuppressWarnings("unchecked")
    void getOrCreateKeepsSpotSymbolsForDaysBeforeCatalogObservationStarted() {
        DailyMarketDataRunRepository runRepository = mock(DailyMarketDataRunRepository.class);
        DailyMarketDataExpectedFileRepository fileRepository = mock(DailyMarketDataExpectedFileRepository.class);
        DailyMarketDataSymbolRunRepository symbolRunRepository = mock(DailyMarketDataSymbolRunRepository.class);
        MarketSymbolRepository symbolRepository = mock(MarketSymbolRepository.class);
        DailyKlineSourceManifestService service = new DailyKlineSourceManifestService(
            runRepository,
            fileRepository,
            symbolRunRepository,
            symbolRepository,
            mock(BinanceMarketSymbolResolver.class),
            new BinancePublicDataUrlBuilder()
        );
        DailyKlineSourceCheckRequest request = request();
        MarketSymbol spot = symbol(MarketType.SPOT, "BTCUSDT");
        ReflectionTestUtils.setField(spot, "firstSeenAt", Instant.parse("2026-08-20T00:00:00Z"));
        when(runRepository.findByTargetDayAndScopeKey(request.targetDay(), request.scopeKey()))
            .thenReturn(Optional.empty());
        when(symbolRepository.findBinanceCatalogObservationStartedAt(MarketType.SPOT.name()))
            .thenReturn(Optional.of(Instant.parse("2026-08-20T00:00:00Z")));
        when(symbolRepository.findBinanceCatalogObservationStartedAt(MarketType.USD_M_FUTURES.name()))
            .thenReturn(Optional.of(Instant.parse("2026-08-20T00:00:00Z")));
        when(symbolRepository.findDailyCollectionCandidates(any(), any(), anyBoolean(), any(), any(), any()))
            .thenReturn(List.of(spot));
        when(runRepository.saveAndFlush(any(DailyMarketDataRun.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(symbolRunRepository.saveAllAndFlush(anyList()))
            .thenAnswer(invocation -> invocation.getArgument(0));

        DailyMarketDataRun run = service.getOrCreate(request);

        assertThat(run.getExpectedFileCount()).isEqualTo(3);
        ArgumentCaptor<List<DailyMarketDataExpectedFile>> filesCaptor = ArgumentCaptor.forClass(List.class);
        verify(fileRepository).saveAll(filesCaptor.capture());
        assertThat(filesCaptor.getValue())
            .extracting(file -> file.getMarketSymbol().getSymbol())
            .containsOnly("BTCUSDT");
    }

    @Test
    @SuppressWarnings("unchecked")
    void manualManifestUsesExplicitSymbolsWithoutCurrentTradingEligibilityFilter() {
        DailyMarketDataRunRepository runRepository = mock(DailyMarketDataRunRepository.class);
        DailyMarketDataExpectedFileRepository fileRepository = mock(DailyMarketDataExpectedFileRepository.class);
        DailyMarketDataSymbolRunRepository symbolRunRepository = mock(DailyMarketDataSymbolRunRepository.class);
        MarketSymbolRepository symbolRepository = mock(MarketSymbolRepository.class);
        BinanceMarketSymbolResolver symbolResolver = mock(BinanceMarketSymbolResolver.class);
        DailyKlineSourceManifestService service = new DailyKlineSourceManifestService(
            runRepository,
            fileRepository,
            symbolRunRepository,
            symbolRepository,
            symbolResolver,
            new BinancePublicDataUrlBuilder()
        );
        DailyKlineSourceCheckRequest request = new DailyKlineSourceCheckRequest(
            LocalDate.parse("2026-08-13"),
            List.of(MarketType.SPOT, MarketType.USD_M_FUTURES),
            List.of("OLDUSDT"),
            List.of("USDT"),
            List.of("1h"),
            12,
            18,
            3,
            Duration.ofHours(1),
            4,
            DailySymbolSelectionMode.MANUAL_EXPLICIT
        );
        when(runRepository.findByTargetDayAndScopeKey(request.targetDay(), request.scopeKey()))
            .thenReturn(Optional.empty());
        when(symbolResolver.findOrCreate(MarketType.SPOT, "OLDUSDT"))
            .thenReturn(symbol(MarketType.SPOT, "OLDUSDT"));
        when(symbolResolver.findOrCreate(MarketType.USD_M_FUTURES, "OLDUSDT"))
            .thenReturn(symbol(MarketType.USD_M_FUTURES, "OLDUSDT"));
        when(runRepository.saveAndFlush(any(DailyMarketDataRun.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(symbolRunRepository.saveAllAndFlush(anyList()))
            .thenAnswer(invocation -> invocation.getArgument(0));

        DailyMarketDataRun run = service.getOrCreate(request);

        assertThat(run.getExpectedFileCount()).isEqualTo(2);
        verify(symbolRepository, never()).findDailyCollectionCandidates(any(), any(), anyBoolean(), any(), any(), any());
        ArgumentCaptor<List<DailyMarketDataExpectedFile>> filesCaptor = ArgumentCaptor.forClass(List.class);
        verify(fileRepository).saveAll(filesCaptor.capture());
        assertThat(filesCaptor.getValue()).extracting(DailyMarketDataExpectedFile::getInterval).containsOnly("1h");
    }

    @Test
    @SuppressWarnings("unchecked")
    void manualAllManifestUsesTheWholeCatalogIncludingCurrentlyDelistedSymbols() {
        DailyMarketDataRunRepository runRepository = mock(DailyMarketDataRunRepository.class);
        DailyMarketDataExpectedFileRepository fileRepository = mock(DailyMarketDataExpectedFileRepository.class);
        DailyMarketDataSymbolRunRepository symbolRunRepository = mock(DailyMarketDataSymbolRunRepository.class);
        MarketSymbolRepository symbolRepository = mock(MarketSymbolRepository.class);
        DailyKlineSourceManifestService service = new DailyKlineSourceManifestService(
            runRepository,
            fileRepository,
            symbolRunRepository,
            symbolRepository,
            mock(BinanceMarketSymbolResolver.class),
            new BinancePublicDataUrlBuilder()
        );
        DailyKlineSourceCheckRequest request = new DailyKlineSourceCheckRequest(
            LocalDate.parse("2026-08-13"),
            List.of(MarketType.SPOT),
            List.of(),
            List.of("USDT"),
            List.of("1d"),
            12,
            18,
            3,
            Duration.ofHours(1),
            4,
            DailySymbolSelectionMode.MANUAL_ALL
        );
        MarketSymbol delisted = symbol(MarketType.SPOT, "OLDUSDT");
        ReflectionTestUtils.setField(delisted, "status", MarketSymbolStatus.DELISTED);
        MarketSymbol futureListing = symbol(MarketType.SPOT, "FUTUREUSDT");
        ReflectionTestUtils.setField(futureListing, "providerListedAt", Instant.parse("2026-08-14T00:00:00Z"));
        when(runRepository.findByTargetDayAndScopeKey(request.targetDay(), request.scopeKey()))
            .thenReturn(Optional.empty());
        when(symbolRepository.findBinanceCatalogObservationStartedAt(MarketType.SPOT.name()))
            .thenReturn(Optional.of(Instant.parse("2026-08-01T00:00:00Z")));
        when(symbolRepository.findAllByExchangeAndMarketType("BINANCE", MarketType.SPOT.name()))
            .thenReturn(List.of(delisted, futureListing));
        when(runRepository.saveAndFlush(any(DailyMarketDataRun.class)))
            .thenAnswer(invocation -> invocation.getArgument(0));
        when(symbolRunRepository.saveAllAndFlush(anyList()))
            .thenAnswer(invocation -> invocation.getArgument(0));

        DailyMarketDataRun run = service.getOrCreate(request);

        assertThat(run.getExpectedFileCount()).isEqualTo(1);
        ArgumentCaptor<List<DailyMarketDataExpectedFile>> filesCaptor = ArgumentCaptor.forClass(List.class);
        verify(fileRepository).saveAll(filesCaptor.capture());
        assertThat(filesCaptor.getValue())
            .extracting(file -> file.getMarketSymbol().getSymbol())
            .containsExactly("OLDUSDT");
        verify(symbolRepository, never()).findDailyCollectionCandidates(any(), any(), anyBoolean(), any(), any(), any());
    }

    private DailyKlineSourceCheckRequest request() {
        return new DailyKlineSourceCheckRequest(
            LocalDate.parse("2026-08-13"),
            List.of(MarketType.SPOT, MarketType.USD_M_FUTURES),
            List.of("BTCUSDT", "ETHUSDT"),
            List.of("USDT"),
            List.of("5m", "1h", "1d"),
            12,
            18,
            3,
            Duration.ofHours(1),
            4
        );
    }

    private MarketSymbol symbol(MarketType marketType, String symbol) {
        MarketSymbol marketSymbol = new MarketSymbol(
            Exchange.BINANCE,
            marketType,
            symbol,
            symbol.replace("USDT", ""),
            "USDT",
            MarketSymbolStatus.TRADING
        );
        ReflectionTestUtils.setField(marketSymbol, "id", (long) (marketType.name() + symbol).hashCode());
        ReflectionTestUtils.setField(marketSymbol, "firstSeenAt", Instant.parse("2026-08-01T00:00:00Z"));
        return marketSymbol;
    }
}
