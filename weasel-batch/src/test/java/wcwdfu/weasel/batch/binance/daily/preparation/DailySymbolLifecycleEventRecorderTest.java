package wcwdfu.weasel.batch.binance.daily.preparation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolLifecycleEventCandidate;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolLifecycleEventRepository;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;

class DailySymbolLifecycleEventRecorderTest {

    @Test
    void recordsEventWithExplicitDailyRunTargetDay() {
        DailyMarketDataSymbolLifecycleEventRepository eventRepository =
            mock(DailyMarketDataSymbolLifecycleEventRepository.class);
        MarketSymbolRepository symbolRepository = mock(MarketSymbolRepository.class);
        DailySymbolLifecycleEventRecorder recorder = new DailySymbolLifecycleEventRecorder(
            eventRepository, symbolRepository
        );
        DailyMarketDataRun run = new DailyMarketDataRun(
            LocalDate.of(2026, 8, 16), "scope", 3, 6, 3, 3
        );
        ReflectionTestUtils.setField(run, "id", 10L);
        MarketSymbol symbol = new MarketSymbol(
            Exchange.BINANCE, MarketType.SPOT, "BTCUSDT", "BTC", "USDT", MarketSymbolStatus.TRADING
        );
        ReflectionTestUtils.setField(symbol, "id", 100L);
        Instant occurredAt = Instant.parse("2026-08-17T00:30:00Z");
        when(symbolRepository.findAllById(List.of(100L))).thenReturn(List.of(symbol));

        recorder.record(run, List.of(new BinanceSymbolLifecycleEventCandidate(
            100L, DailyMarketDataSymbolLifecycleEventType.NEW, occurredAt, null
        )));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<DailyMarketDataSymbolLifecycleEvent>> captor =
            ArgumentCaptor.forClass(List.class);
        verify(eventRepository).saveAll(captor.capture());
        assertThat(captor.getValue()).singleElement().satisfies(event -> {
            assertThat(event.getTargetDay()).isEqualTo(LocalDate.of(2026, 8, 16));
            assertThat(event.getDailyRun()).isSameAs(run);
            assertThat(event.getOccurredAt()).isEqualTo(occurredAt);
        });
    }

    @Test
    void skipsAlreadyRecordedAndRepeatedCandidatesWithoutWritingDuplicates() {
        DailyMarketDataSymbolLifecycleEventRepository eventRepository =
            mock(DailyMarketDataSymbolLifecycleEventRepository.class);
        MarketSymbolRepository symbolRepository = mock(MarketSymbolRepository.class);
        DailySymbolLifecycleEventRecorder recorder = new DailySymbolLifecycleEventRecorder(
            eventRepository, symbolRepository
        );
        DailyMarketDataRun run = new DailyMarketDataRun(
            LocalDate.of(2026, 8, 16), "scope", 3, 6, 3, 3
        );
        ReflectionTestUtils.setField(run, "id", 10L);
        MarketSymbol symbol = new MarketSymbol(
            Exchange.BINANCE, MarketType.SPOT, "BTCUSDT", "BTC", "USDT", MarketSymbolStatus.TRADING
        );
        ReflectionTestUtils.setField(symbol, "id", 100L);
        DailyMarketDataSymbolLifecycleEvent existing = new DailyMarketDataSymbolLifecycleEvent(
            DailyMarketDataSymbolLifecycleEventType.NEW,
            run,
            symbol,
            Instant.parse("2026-08-17T00:20:00Z"),
            null
        );
        BinanceSymbolLifecycleEventCandidate candidate = new BinanceSymbolLifecycleEventCandidate(
            100L,
            DailyMarketDataSymbolLifecycleEventType.NEW,
            Instant.parse("2026-08-17T00:30:00Z"),
            null
        );
        when(symbolRepository.findAllById(List.of(100L))).thenReturn(List.of(symbol));
        when(eventRepository.findAllByDailyRunIdAndMarketSymbolIdIn(10L, List.of(100L)))
            .thenReturn(List.of(existing));

        recorder.record(run, List.of(candidate, candidate));

        verify(eventRepository, never()).saveAll(org.mockito.ArgumentMatchers.anyList());
    }
}
