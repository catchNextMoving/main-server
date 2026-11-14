package wcwdfu.weasel.batch.binance.daily.preparation

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolLifecycleEventCandidate
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolLifecycleEventRepository
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository
import java.time.Instant
import java.time.LocalDate

class DailySymbolLifecycleEventRecorderTest {
    @Test
    fun recordsEventWithExplicitDailyRunTargetDay() {
        val eventRepository: DailyMarketDataSymbolLifecycleEventRepository? =
            Mockito.mock<DailyMarketDataSymbolLifecycleEventRepository>(DailyMarketDataSymbolLifecycleEventRepository::class.java)
        val symbolRepository: MarketSymbolRepository =
            Mockito.mock<MarketSymbolRepository>(MarketSymbolRepository::class.java)
        val recorder = DailySymbolLifecycleEventRecorder(
            eventRepository!!, symbolRepository
        )
        val run = DailyMarketDataRun(
            LocalDate.of(2026, 8, 16), "scope", 3, 6, 3, 3
        )
        ReflectionTestUtils.setField(run, "id", 10L)
        val symbol = MarketSymbol(
            Exchange.BINANCE, MarketType.SPOT, "BTCUSDT", "BTC", "USDT", MarketSymbolStatus.TRADING
        )
        ReflectionTestUtils.setField(symbol, "id", 100L)
        val occurredAt = Instant.parse("2026-08-17T00:30:00Z")
        org.mockito.kotlin.whenever(symbolRepository.findAllById(mutableListOf<Long>(100L)))
            .thenReturn(
                java.util.List.of<MarketSymbol>(symbol)
            )

        recorder.record(
            run, java.util.List.of<BinanceSymbolLifecycleEventCandidate>(
                BinanceSymbolLifecycleEventCandidate(
                    100L, DailyMarketDataSymbolLifecycleEventType.NEW, occurredAt, null
                )
            )
        )

        val captor =
            org.mockito.kotlin.argumentCaptor<MutableList<DailyMarketDataSymbolLifecycleEvent>>()
        Mockito.verify<DailyMarketDataSymbolLifecycleEventRepository>(eventRepository)
            .saveAll<DailyMarketDataSymbolLifecycleEvent>(captor.capture())
        Assertions.assertThat<DailyMarketDataSymbolLifecycleEvent?>(captor.lastValue).singleElement().satisfies(
            ThrowingConsumer { event: DailyMarketDataSymbolLifecycleEvent ->
                Assertions.assertThat(event.targetDay).isEqualTo(LocalDate.of(2026, 8, 16))
                Assertions.assertThat<DailyMarketDataRun?>(event.dailyRun).isSameAs(run)
                Assertions.assertThat(event.occurredAt).isEqualTo(occurredAt)
            })
    }

    @Test
    fun skipsAlreadyRecordedAndRepeatedCandidatesWithoutWritingDuplicates() {
        val eventRepository: DailyMarketDataSymbolLifecycleEventRepository =
            Mockito.mock<DailyMarketDataSymbolLifecycleEventRepository>(DailyMarketDataSymbolLifecycleEventRepository::class.java)
        val symbolRepository: MarketSymbolRepository =
            Mockito.mock<MarketSymbolRepository>(MarketSymbolRepository::class.java)
        val recorder = DailySymbolLifecycleEventRecorder(
            eventRepository, symbolRepository
        )
        val run = DailyMarketDataRun(
            LocalDate.of(2026, 8, 16), "scope", 3, 6, 3, 3
        )
        ReflectionTestUtils.setField(run, "id", 10L)
        val symbol = MarketSymbol(
            Exchange.BINANCE, MarketType.SPOT, "BTCUSDT", "BTC", "USDT", MarketSymbolStatus.TRADING
        )
        ReflectionTestUtils.setField(symbol, "id", 100L)
        val existing = DailyMarketDataSymbolLifecycleEvent(
            DailyMarketDataSymbolLifecycleEventType.NEW,
            run,
            symbol,
            Instant.parse("2026-08-17T00:20:00Z"),
            null
        )
        val candidate = BinanceSymbolLifecycleEventCandidate(
            100L,
            DailyMarketDataSymbolLifecycleEventType.NEW,
            Instant.parse("2026-08-17T00:30:00Z"),
            null
        )
        org.mockito.kotlin.whenever(symbolRepository.findAllById(mutableListOf<Long>(100L)))
            .thenReturn(
                java.util.List.of<MarketSymbol>(symbol)
            )
        org.mockito.kotlin.whenever(
            eventRepository.findAllByDailyRunIdAndMarketSymbolIdIn(
                10L,
                mutableListOf<Long>(100L)
            )
        )
            .thenReturn(java.util.List.of<DailyMarketDataSymbolLifecycleEvent>(existing))

        recorder.record(run, java.util.List.of<BinanceSymbolLifecycleEventCandidate>(candidate, candidate))

        Mockito.verify<DailyMarketDataSymbolLifecycleEventRepository>(eventRepository, Mockito.never())
            .saveAll<DailyMarketDataSymbolLifecycleEvent>(
                ArgumentMatchers.anyList<DailyMarketDataSymbolLifecycleEvent?>()
            )
    }
}
