package wcwdfu.weasel.batch.binance.catalog.persistence

import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatusHistory
import wcwdfu.weasel.market.symbol.domain.MarketType

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.assertj.core.api.iterable.ThrowingExtractor
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.batch.binance.catalog.BinanceSymbolInfo
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleReasonCode
import wcwdfu.weasel.market.symbol.domain.*
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository
import wcwdfu.weasel.market.symbol.infra.MarketSymbolStatusHistoryRepository
import java.time.Instant

class BinanceSymbolCatalogWriterTest {
    @Test
    fun synchronizeCreatesUpdatesAndTracksMissingSymbols() {
        val symbolRepository: MarketSymbolRepository =
            Mockito.mock<MarketSymbolRepository>(MarketSymbolRepository::class.java)
        val historyRepository: MarketSymbolStatusHistoryRepository? =
            Mockito.mock<MarketSymbolStatusHistoryRepository>(
                MarketSymbolStatusHistoryRepository::class.java
            )
        val writer = BinanceSymbolCatalogWriter(symbolRepository, historyRepository!!)
        val btc = symbol("BTCUSDT")
        val eth = symbol("ETHUSDT")
        org.mockito.kotlin.whenever(
            symbolRepository.findAllByExchangeAndMarketType(
                Exchange.BINANCE.name,
                MarketType.SPOT.name
            )
        ).thenReturn(java.util.List.of<MarketSymbol>(btc, eth))
        org.mockito.kotlin.whenever(
            symbolRepository.save<MarketSymbol>(
                org.mockito.kotlin.any<MarketSymbol>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val observedAt = Instant.parse("2026-08-14T02:00:00Z")
        val result = writer.synchronize(
            MarketType.SPOT,
            mutableListOf<String>("USDT"),
            java.util.List.of<BinanceSymbolInfo>(
                info("BTCUSDT", MarketSymbolStatus.BREAK, "BREAK"),
                info("XRPUSDT", MarketSymbolStatus.TRADING, "TRADING")
            ),
            observedAt,
            3
        )

        Assertions.assertThat(result.observedSymbolCount).isEqualTo(2)
        Assertions.assertThat(result.createdSymbolCount).isEqualTo(1)
        Assertions.assertThat(result.updatedSymbolCount).isEqualTo(1)
        Assertions.assertThat(result.statusChangedSymbolCount).isEqualTo(2)
        Assertions.assertThat(result.missingSymbolCount).isEqualTo(1)
        Assertions.assertThat(result.delistedByAbsenceCount).isZero()
        Assertions.assertThat<BinanceSymbolLifecycleEventCandidate?>(result.lifecycleEvents)
            .extracting<DailyMarketDataSymbolLifecycleEventType?, RuntimeException?>(ThrowingExtractor { event: BinanceSymbolLifecycleEventCandidate -> event.eventType })
            .containsExactly(DailyMarketDataSymbolLifecycleEventType.NEW)
        Assertions.assertThat<MarketSymbolStatus?>(btc.status).isEqualTo(MarketSymbolStatus.BREAK)
        Assertions.assertThat(eth.missingObservationCount).isEqualTo(1)

        val historyCaptor = org.mockito.kotlin.argumentCaptor<MarketSymbolStatusHistory>()
        Mockito.verify<MarketSymbolStatusHistoryRepository>(historyRepository, Mockito.times(2))
            .save<MarketSymbolStatusHistory>(historyCaptor.capture())
        Assertions.assertThat<MarketSymbolStatusHistory?>(historyCaptor.allValues)
            .extracting<String?, RuntimeException?>(ThrowingExtractor { obj: MarketSymbolStatusHistory -> obj.providerStatus })
            .containsExactly("BREAK", "TRADING")
    }

    @Test
    fun synchronizeUpdatesExistingSymbolThatDidNotHaveQuoteMetadata() {
        val symbolRepository: MarketSymbolRepository =
            Mockito.mock<MarketSymbolRepository>(MarketSymbolRepository::class.java)
        val historyRepository: MarketSymbolStatusHistoryRepository? =
            Mockito.mock<MarketSymbolStatusHistoryRepository>(
                MarketSymbolStatusHistoryRepository::class.java
            )
        val writer = BinanceSymbolCatalogWriter(symbolRepository, historyRepository!!)
        val existing = MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "NEWUSDT",
            null,
            null,
            MarketSymbolStatus.UNKNOWN
        )
        org.mockito.kotlin.whenever(
            symbolRepository.findAllByExchangeAndMarketType(
                Exchange.BINANCE.name,
                MarketType.SPOT.name
            )
        ).thenReturn(java.util.List.of<MarketSymbol>(existing))
        org.mockito.kotlin.whenever(
            symbolRepository.save<MarketSymbol>(
                org.mockito.kotlin.any<MarketSymbol>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val result = writer.synchronize(
            MarketType.SPOT,
            mutableListOf<String>("USDT"),
            java.util.List.of<BinanceSymbolInfo>(info("NEWUSDT", MarketSymbolStatus.TRADING, "TRADING")),
            Instant.parse("2026-08-14T02:00:00Z"),
            3
        )

        Assertions.assertThat(result.createdSymbolCount).isZero()
        Assertions.assertThat(result.updatedSymbolCount).isEqualTo(1)
        Assertions.assertThat(existing.quoteAsset).isEqualTo("USDT")
        Assertions.assertThat(existing.displayName).isEqualTo("NEW/USDT")
    }

    @Test
    fun synchronizeEmitsUnsupportedCompletedEventWhenMissingThresholdIsReached() {
        val symbolRepository: MarketSymbolRepository =
            Mockito.mock<MarketSymbolRepository>(MarketSymbolRepository::class.java)
        val historyRepository: MarketSymbolStatusHistoryRepository? =
            Mockito.mock<MarketSymbolStatusHistoryRepository>(
                MarketSymbolStatusHistoryRepository::class.java
            )
        val writer = BinanceSymbolCatalogWriter(symbolRepository, historyRepository!!)
        val btc = symbol("BTCUSDT")
        val eth = symbol("ETHUSDT")
        ReflectionTestUtils.setField(btc, "id", 1L)
        ReflectionTestUtils.setField(eth, "id", 2L)
        org.mockito.kotlin.whenever(
            symbolRepository.findAllByExchangeAndMarketType(
                Exchange.BINANCE.name, MarketType.SPOT.name
            )
        ).thenReturn(java.util.List.of<MarketSymbol>(btc, eth))
        org.mockito.kotlin.whenever(
            symbolRepository.save<MarketSymbol>(
                org.mockito.kotlin.any<MarketSymbol>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val result = writer.synchronize(
            MarketType.SPOT,
            mutableListOf<String>("USDT"),
            java.util.List.of<BinanceSymbolInfo>(info("BTCUSDT", MarketSymbolStatus.TRADING, "TRADING")),
            Instant.parse("2026-08-17T00:30:00Z"),
            1
        )

        Assertions.assertThat<BinanceSymbolLifecycleEventCandidate?>(result.lifecycleEvents).singleElement().satisfies(
            ThrowingConsumer { event: BinanceSymbolLifecycleEventCandidate ->
                Assertions.assertThat(event.symbolId).isEqualTo(2L)
                Assertions.assertThat<DailyMarketDataSymbolLifecycleEventType?>(event.eventType)
                    .isEqualTo(DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED)
                Assertions.assertThat<DailyMarketDataSymbolLifecycleReasonCode?>(event.reasonCode)
                    .isEqualTo(DailyMarketDataSymbolLifecycleReasonCode.MISSING_FROM_EXCHANGE_INFO_CONFIRMED)
            })
    }

    private fun symbol(symbol: String): MarketSymbol {
        val marketSymbol = MarketSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            symbol,
            symbol.replace("USDT", ""),
            "USDT",
            MarketSymbolStatus.TRADING
        )
        marketSymbol.observeProviderState(
            marketSymbol.baseAsset,
            "USDT",
            MarketSymbolStatus.TRADING,
            "TRADING",
            null,
            null,
            Instant.parse("2026-08-13T02:00:00Z")
        )
        return marketSymbol
    }

    private fun info(symbol: String, status: MarketSymbolStatus?, providerStatus: String?): BinanceSymbolInfo {
        return BinanceSymbolInfo(
            MarketType.SPOT,
            symbol,
            symbol.replace("USDT", ""),
            "USDT",
            status,
            providerStatus,
            null,
            null
        )
    }
}
