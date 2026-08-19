package wcwdfu.weasel.batch.binance.discovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncResult;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolInfo;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatusHistory;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolStatusHistoryRepository;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleReasonCode;

class BinanceSymbolCatalogWriterTest {

    @Test
    void synchronizeCreatesUpdatesAndTracksMissingSymbols() {
        MarketSymbolRepository symbolRepository = mock(MarketSymbolRepository.class);
        MarketSymbolStatusHistoryRepository historyRepository = mock(MarketSymbolStatusHistoryRepository.class);
        BinanceSymbolCatalogWriter writer = new BinanceSymbolCatalogWriter(symbolRepository, historyRepository);
        MarketSymbol btc = symbol("BTCUSDT");
        MarketSymbol eth = symbol("ETHUSDT");
        when(symbolRepository.findAllByExchangeAndMarketType(
            Exchange.BINANCE.name(),
            MarketType.SPOT.name()
        )).thenReturn(List.of(btc, eth));
        when(symbolRepository.save(any(MarketSymbol.class))).thenAnswer(invocation -> invocation.getArgument(0));

        Instant observedAt = Instant.parse("2026-08-14T02:00:00Z");
        BinanceSymbolCatalogSyncResult result = writer.synchronize(
            MarketType.SPOT,
            List.of("USDT"),
            List.of(
                info("BTCUSDT", MarketSymbolStatus.BREAK, "BREAK"),
                info("XRPUSDT", MarketSymbolStatus.TRADING, "TRADING")
            ),
            observedAt,
            3
        );

        assertThat(result.observedSymbolCount()).isEqualTo(2);
        assertThat(result.createdSymbolCount()).isEqualTo(1);
        assertThat(result.updatedSymbolCount()).isEqualTo(1);
        assertThat(result.statusChangedSymbolCount()).isEqualTo(2);
        assertThat(result.missingSymbolCount()).isEqualTo(1);
        assertThat(result.delistedByAbsenceCount()).isZero();
        assertThat(result.lifecycleEvents())
            .extracting(event -> event.eventType())
            .containsExactly(DailyMarketDataSymbolLifecycleEventType.NEW);
        assertThat(btc.getStatus()).isEqualTo(MarketSymbolStatus.BREAK);
        assertThat(eth.getMissingObservationCount()).isEqualTo(1);

        ArgumentCaptor<MarketSymbolStatusHistory> historyCaptor = ArgumentCaptor.forClass(
            MarketSymbolStatusHistory.class
        );
        verify(historyRepository, org.mockito.Mockito.times(2)).save(historyCaptor.capture());
        assertThat(historyCaptor.getAllValues())
            .extracting(MarketSymbolStatusHistory::getProviderStatus)
            .containsExactly("BREAK", "TRADING");
    }

    @Test
    void synchronizeUpdatesExistingSymbolThatDidNotHaveQuoteMetadata() {
        MarketSymbolRepository symbolRepository = mock(MarketSymbolRepository.class);
        MarketSymbolStatusHistoryRepository historyRepository = mock(MarketSymbolStatusHistoryRepository.class);
        BinanceSymbolCatalogWriter writer = new BinanceSymbolCatalogWriter(symbolRepository, historyRepository);
        MarketSymbol existing = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "NEWUSDT",
            null,
            null,
            MarketSymbolStatus.UNKNOWN
        );
        when(symbolRepository.findAllByExchangeAndMarketType(
            Exchange.BINANCE.name(),
            MarketType.SPOT.name()
        )).thenReturn(List.of(existing));
        when(symbolRepository.save(any(MarketSymbol.class))).thenAnswer(invocation -> invocation.getArgument(0));

        BinanceSymbolCatalogSyncResult result = writer.synchronize(
            MarketType.SPOT,
            List.of("USDT"),
            List.of(info("NEWUSDT", MarketSymbolStatus.TRADING, "TRADING")),
            Instant.parse("2026-08-14T02:00:00Z"),
            3
        );

        assertThat(result.createdSymbolCount()).isZero();
        assertThat(result.updatedSymbolCount()).isEqualTo(1);
        assertThat(existing.getQuoteAsset()).isEqualTo("USDT");
        assertThat(existing.getDisplayName()).isEqualTo("NEW/USDT");
    }

    @Test
    void synchronizeEmitsUnsupportedCompletedEventWhenMissingThresholdIsReached() {
        MarketSymbolRepository symbolRepository = mock(MarketSymbolRepository.class);
        MarketSymbolStatusHistoryRepository historyRepository = mock(MarketSymbolStatusHistoryRepository.class);
        BinanceSymbolCatalogWriter writer = new BinanceSymbolCatalogWriter(symbolRepository, historyRepository);
        MarketSymbol btc = symbol("BTCUSDT");
        MarketSymbol eth = symbol("ETHUSDT");
        ReflectionTestUtils.setField(btc, "id", 1L);
        ReflectionTestUtils.setField(eth, "id", 2L);
        when(symbolRepository.findAllByExchangeAndMarketType(
            Exchange.BINANCE.name(), MarketType.SPOT.name()
        )).thenReturn(List.of(btc, eth));
        when(symbolRepository.save(any(MarketSymbol.class))).thenAnswer(invocation -> invocation.getArgument(0));

        BinanceSymbolCatalogSyncResult result = writer.synchronize(
            MarketType.SPOT,
            List.of("USDT"),
            List.of(info("BTCUSDT", MarketSymbolStatus.TRADING, "TRADING")),
            Instant.parse("2026-08-17T00:30:00Z"),
            1
        );

        assertThat(result.lifecycleEvents()).singleElement().satisfies(event -> {
            assertThat(event.symbolId()).isEqualTo(2L);
            assertThat(event.eventType())
                .isEqualTo(DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED);
            assertThat(event.reasonCode())
                .isEqualTo(DailyMarketDataSymbolLifecycleReasonCode.MISSING_FROM_EXCHANGE_INFO_CONFIRMED);
        });
    }

    private MarketSymbol symbol(String symbol) {
        MarketSymbol marketSymbol = new MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            symbol,
            symbol.replace("USDT", ""),
            "USDT",
            MarketSymbolStatus.TRADING
        );
        marketSymbol.observeProviderState(
            marketSymbol.getBaseAsset(),
            "USDT",
            MarketSymbolStatus.TRADING,
            "TRADING",
            null,
            null,
            Instant.parse("2026-08-13T02:00:00Z")
        );
        return marketSymbol;
    }

    private BinanceSymbolInfo info(String symbol, MarketSymbolStatus status, String providerStatus) {
        return new BinanceSymbolInfo(
            MarketType.SPOT,
            symbol,
            symbol.replace("USDT", ""),
            "USDT",
            status,
            providerStatus,
            null,
            null
        );
    }
}
