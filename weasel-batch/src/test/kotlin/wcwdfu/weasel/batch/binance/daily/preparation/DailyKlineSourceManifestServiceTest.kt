package wcwdfu.weasel.batch.binance.daily.preparation

import java.util.Optional

import org.assertj.core.api.Assertions
import org.assertj.core.api.iterable.ThrowingExtractor
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceMarketSymbolResolver
import wcwdfu.weasel.batch.binance.infra.archive.BinancePublicDataUrlBuilder
import wcwdfu.weasel.market.collection.domain.DailyMarketDataExpectedFile
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import wcwdfu.weasel.market.collection.infra.DailyMarketDataExpectedFileRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolRunRepository
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.*

class DailyKlineSourceManifestServiceTest {
    @Test
    fun getOrCreateFreezesEverySymbolAndIntervalIntoManifest() {
        val runRepository: DailyMarketDataRunRepository = Mockito.mock<DailyMarketDataRunRepository>(
            DailyMarketDataRunRepository::class.java
        )
        val fileRepository: DailyMarketDataExpectedFileRepository? =
            Mockito.mock<DailyMarketDataExpectedFileRepository>(
                DailyMarketDataExpectedFileRepository::class.java
            )
        val symbolRunRepository: DailyMarketDataSymbolRunRepository = Mockito.mock<DailyMarketDataSymbolRunRepository>(
            DailyMarketDataSymbolRunRepository::class.java
        )
        val symbolRepository: MarketSymbolRepository =
            Mockito.mock<MarketSymbolRepository>(MarketSymbolRepository::class.java)
        val service = DailyKlineSourceManifestService(
            runRepository,
            fileRepository!!,
            symbolRunRepository,
            symbolRepository,
            Mockito.mock<BinanceMarketSymbolResolver>(BinanceMarketSymbolResolver::class.java),
            BinancePublicDataUrlBuilder()
        )
        val request = request()
        org.mockito.kotlin.whenever(
            runRepository.findByTargetDayAndScopeKey(
                request.targetDay,
                request.scopeKey()
            )
        )
            .thenReturn(Optional.empty<DailyMarketDataRun>())
        org.mockito.kotlin.whenever(
            symbolRepository.findDailyCollectionCandidates(
                org.mockito.kotlin.anyOrNull<MutableList<String>>(),
                org.mockito.kotlin.anyOrNull<MutableList<String>>(),
                ArgumentMatchers.anyBoolean(),
                org.mockito.kotlin.anyOrNull<MutableList<String>>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        )
            .thenReturn(
                java.util.List.of<MarketSymbol>(
                    symbol(MarketType.SPOT, "BTCUSDT"),
                    symbol(MarketType.USD_M_FUTURES, "ETHUSDT")
                )
            )
        org.mockito.kotlin.whenever(
            runRepository.saveAndFlush<DailyMarketDataRun>(
                org.mockito.kotlin.any<DailyMarketDataRun>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            symbolRunRepository.saveAllAndFlush<DailyMarketDataSymbolRun>(
                ArgumentMatchers.anyList<DailyMarketDataSymbolRun?>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val run = service.getOrCreate(request)

        Assertions.assertThat(run.expectedFileCount).isEqualTo(6)
        val filesCaptor = org.mockito.kotlin.argumentCaptor<MutableList<DailyMarketDataExpectedFile>>()
        Mockito.verify<DailyMarketDataExpectedFileRepository>(fileRepository)
            .saveAll<DailyMarketDataExpectedFile>(filesCaptor.capture())
        Assertions.assertThat<DailyMarketDataExpectedFile?>(filesCaptor.lastValue).hasSize(6)
        Assertions.assertThat<DailyMarketDataExpectedFile?>(filesCaptor.lastValue)
            .extracting<String?, RuntimeException?>(ThrowingExtractor { obj: DailyMarketDataExpectedFile -> obj.sourceUrl })
            .contains(
                "https://data.binance.vision/data/spot/daily/klines/BTCUSDT/5m/BTCUSDT-5m-2026-08-13.zip",
                "https://data.binance.vision/data/futures/um/daily/klines/ETHUSDT/1d/ETHUSDT-1d-2026-08-13.zip"
            )
        Mockito.verify<MarketSymbolRepository>(symbolRepository).findDailyCollectionCandidates(
            org.mockito.kotlin.anyOrNull<MutableList<String>>(),
            org.mockito.kotlin.eq(mutableListOf<String>("BTCUSDT", "ETHUSDT")),
            org.mockito.kotlin.eq(false),
            org.mockito.kotlin.anyOrNull<MutableList<String>>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
    }

    @Test
    fun getOrCreateExcludesSymbolsListedAfterTargetDay() {
        val runRepository: DailyMarketDataRunRepository = Mockito.mock<DailyMarketDataRunRepository>(
            DailyMarketDataRunRepository::class.java
        )
        val fileRepository: DailyMarketDataExpectedFileRepository? =
            Mockito.mock<DailyMarketDataExpectedFileRepository>(
                DailyMarketDataExpectedFileRepository::class.java
            )
        val symbolRunRepository: DailyMarketDataSymbolRunRepository = Mockito.mock<DailyMarketDataSymbolRunRepository>(
            DailyMarketDataSymbolRunRepository::class.java
        )
        val symbolRepository: MarketSymbolRepository =
            Mockito.mock<MarketSymbolRepository>(MarketSymbolRepository::class.java)
        val service = DailyKlineSourceManifestService(
            runRepository,
            fileRepository!!,
            symbolRunRepository,
            symbolRepository,
            Mockito.mock<BinanceMarketSymbolResolver>(BinanceMarketSymbolResolver::class.java),
            BinancePublicDataUrlBuilder()
        )
        val request = request()
        val existingSpot = symbol(MarketType.SPOT, "BTCUSDT")
        val newSpot = symbol(MarketType.SPOT, "NEWSPOTUSDT")
        val existingFutures = symbol(MarketType.USD_M_FUTURES, "ETHUSDT")
        val newFutures = symbol(MarketType.USD_M_FUTURES, "NEWFUTURESUSDT")
        ReflectionTestUtils.setField(existingSpot, "firstSeenAt", Instant.parse("2026-08-01T00:00:00Z"))
        ReflectionTestUtils.setField(newSpot, "firstSeenAt", Instant.parse("2026-08-14T00:00:00Z"))
        ReflectionTestUtils.setField(existingFutures, "firstSeenAt", Instant.parse("2026-08-14T00:00:00Z"))
        ReflectionTestUtils.setField(existingFutures, "providerListedAt", Instant.parse("2026-08-01T00:00:00Z"))
        ReflectionTestUtils.setField(newFutures, "firstSeenAt", Instant.parse("2026-08-01T00:00:00Z"))
        ReflectionTestUtils.setField(newFutures, "providerListedAt", Instant.parse("2026-08-14T00:00:00Z"))
        org.mockito.kotlin.whenever(
            runRepository.findByTargetDayAndScopeKey(
                request.targetDay,
                request.scopeKey()
            )
        )
            .thenReturn(Optional.empty<DailyMarketDataRun>())
        org.mockito.kotlin.whenever(symbolRepository.findBinanceCatalogObservationStartedAt(MarketType.SPOT.name))
            .thenReturn(Optional.of<Instant>(Instant.parse("2026-08-01T00:00:00Z")))
        org.mockito.kotlin.whenever(symbolRepository.findBinanceCatalogObservationStartedAt(MarketType.USD_M_FUTURES.name))
            .thenReturn(Optional.of<Instant>(Instant.parse("2026-08-01T00:00:00Z")))
        org.mockito.kotlin.whenever(
            symbolRepository.findDailyCollectionCandidates(
                org.mockito.kotlin.anyOrNull<MutableList<String>>(),
                org.mockito.kotlin.anyOrNull<MutableList<String>>(),
                ArgumentMatchers.anyBoolean(),
                org.mockito.kotlin.anyOrNull<MutableList<String>>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        )
            .thenReturn(java.util.List.of<MarketSymbol>(existingSpot, newSpot, existingFutures, newFutures))
        org.mockito.kotlin.whenever(
            runRepository.saveAndFlush<DailyMarketDataRun>(
                org.mockito.kotlin.any<DailyMarketDataRun>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            symbolRunRepository.saveAllAndFlush<DailyMarketDataSymbolRun>(
                ArgumentMatchers.anyList<DailyMarketDataSymbolRun?>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val run = service.getOrCreate(request)

        Assertions.assertThat(run.expectedFileCount).isEqualTo(6)
        val filesCaptor = org.mockito.kotlin.argumentCaptor<MutableList<DailyMarketDataExpectedFile>>()
        Mockito.verify<DailyMarketDataExpectedFileRepository>(fileRepository)
            .saveAll<DailyMarketDataExpectedFile>(filesCaptor.capture())
        Assertions.assertThat<DailyMarketDataExpectedFile?>(filesCaptor.lastValue)
            .extracting<String?, RuntimeException?>(ThrowingExtractor { file: DailyMarketDataExpectedFile ->
                file.marketSymbol!!.symbol
            })
            .containsOnly("BTCUSDT", "ETHUSDT")
    }

    @Test
    fun getOrCreateKeepsSpotSymbolsForDaysBeforeCatalogObservationStarted() {
        val runRepository: DailyMarketDataRunRepository = Mockito.mock<DailyMarketDataRunRepository>(
            DailyMarketDataRunRepository::class.java
        )
        val fileRepository: DailyMarketDataExpectedFileRepository? =
            Mockito.mock<DailyMarketDataExpectedFileRepository>(
                DailyMarketDataExpectedFileRepository::class.java
            )
        val symbolRunRepository: DailyMarketDataSymbolRunRepository = Mockito.mock<DailyMarketDataSymbolRunRepository>(
            DailyMarketDataSymbolRunRepository::class.java
        )
        val symbolRepository: MarketSymbolRepository =
            Mockito.mock<MarketSymbolRepository>(MarketSymbolRepository::class.java)
        val service = DailyKlineSourceManifestService(
            runRepository,
            fileRepository!!,
            symbolRunRepository,
            symbolRepository,
            Mockito.mock<BinanceMarketSymbolResolver>(BinanceMarketSymbolResolver::class.java),
            BinancePublicDataUrlBuilder()
        )
        val request = request()
        val spot = symbol(MarketType.SPOT, "BTCUSDT")
        ReflectionTestUtils.setField(spot, "firstSeenAt", Instant.parse("2026-08-20T00:00:00Z"))
        org.mockito.kotlin.whenever(
            runRepository.findByTargetDayAndScopeKey(
                request.targetDay,
                request.scopeKey()
            )
        )
            .thenReturn(Optional.empty<DailyMarketDataRun>())
        org.mockito.kotlin.whenever(symbolRepository.findBinanceCatalogObservationStartedAt(MarketType.SPOT.name))
            .thenReturn(Optional.of<Instant>(Instant.parse("2026-08-20T00:00:00Z")))
        org.mockito.kotlin.whenever(symbolRepository.findBinanceCatalogObservationStartedAt(MarketType.USD_M_FUTURES.name))
            .thenReturn(Optional.of<Instant>(Instant.parse("2026-08-20T00:00:00Z")))
        org.mockito.kotlin.whenever(
            symbolRepository.findDailyCollectionCandidates(
                org.mockito.kotlin.anyOrNull<MutableList<String>>(),
                org.mockito.kotlin.anyOrNull<MutableList<String>>(),
                ArgumentMatchers.anyBoolean(),
                org.mockito.kotlin.anyOrNull<MutableList<String>>(),
                org.mockito.kotlin.anyOrNull<Instant>(),
                org.mockito.kotlin.anyOrNull<Instant>()
            )
        )
            .thenReturn(java.util.List.of<MarketSymbol>(spot))
        org.mockito.kotlin.whenever(
            runRepository.saveAndFlush<DailyMarketDataRun>(
                org.mockito.kotlin.any<DailyMarketDataRun>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            symbolRunRepository.saveAllAndFlush<DailyMarketDataSymbolRun>(
                ArgumentMatchers.anyList<DailyMarketDataSymbolRun?>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val run = service.getOrCreate(request)

        Assertions.assertThat(run.expectedFileCount).isEqualTo(3)
        val filesCaptor = org.mockito.kotlin.argumentCaptor<MutableList<DailyMarketDataExpectedFile>>()
        Mockito.verify<DailyMarketDataExpectedFileRepository>(fileRepository)
            .saveAll<DailyMarketDataExpectedFile>(filesCaptor.capture())
        Assertions.assertThat<DailyMarketDataExpectedFile?>(filesCaptor.lastValue)
            .extracting<String?, RuntimeException?>(ThrowingExtractor { file: DailyMarketDataExpectedFile ->
                file.marketSymbol!!.symbol
            })
            .containsOnly("BTCUSDT")
    }

    @Test
    fun manualManifestUsesExplicitSymbolsWithoutCurrentTradingEligibilityFilter() {
        val runRepository: DailyMarketDataRunRepository = Mockito.mock<DailyMarketDataRunRepository>(
            DailyMarketDataRunRepository::class.java
        )
        val fileRepository: DailyMarketDataExpectedFileRepository? =
            Mockito.mock<DailyMarketDataExpectedFileRepository>(
                DailyMarketDataExpectedFileRepository::class.java
            )
        val symbolRunRepository: DailyMarketDataSymbolRunRepository = Mockito.mock<DailyMarketDataSymbolRunRepository>(
            DailyMarketDataSymbolRunRepository::class.java
        )
        val symbolRepository: MarketSymbolRepository? =
            Mockito.mock<MarketSymbolRepository>(MarketSymbolRepository::class.java)
        val symbolResolver: BinanceMarketSymbolResolver =
            Mockito.mock<BinanceMarketSymbolResolver>(BinanceMarketSymbolResolver::class.java)
        val service = DailyKlineSourceManifestService(
            runRepository,
            fileRepository!!,
            symbolRunRepository,
            symbolRepository!!,
            symbolResolver,
            BinancePublicDataUrlBuilder()
        )
        val request = DailyKlineSourceCheckRequest(
            LocalDate.parse("2026-08-13"),
            java.util.List.of<MarketType>(MarketType.SPOT, MarketType.USD_M_FUTURES),
            mutableListOf<String>("OLDUSDT"),
            mutableListOf<String>("USDT"),
            mutableListOf<String>("1h"),
            12,
            18,
            3,
            Duration.ofHours(1),
            4,
            DailySymbolSelectionMode.MANUAL_EXPLICIT
        )
        org.mockito.kotlin.whenever(
            runRepository.findByTargetDayAndScopeKey(
                request.targetDay,
                request.scopeKey()
            )
        )
            .thenReturn(Optional.empty<DailyMarketDataRun>())
        org.mockito.kotlin.whenever(symbolResolver.findOrCreate(MarketType.SPOT, "OLDUSDT"))
            .thenReturn(symbol(MarketType.SPOT, "OLDUSDT"))
        org.mockito.kotlin.whenever(symbolResolver.findOrCreate(MarketType.USD_M_FUTURES, "OLDUSDT"))
            .thenReturn(symbol(MarketType.USD_M_FUTURES, "OLDUSDT"))
        org.mockito.kotlin.whenever(
            runRepository.saveAndFlush<DailyMarketDataRun>(
                org.mockito.kotlin.any<DailyMarketDataRun>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            symbolRunRepository.saveAllAndFlush<DailyMarketDataSymbolRun>(
                ArgumentMatchers.anyList<DailyMarketDataSymbolRun?>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val run = service.getOrCreate(request)

        Assertions.assertThat(run.expectedFileCount).isEqualTo(2)
        Mockito.verify<MarketSymbolRepository>(symbolRepository, Mockito.never()).findDailyCollectionCandidates(
            org.mockito.kotlin.anyOrNull<MutableList<String>>(),
            org.mockito.kotlin.anyOrNull<MutableList<String>>(),
            ArgumentMatchers.anyBoolean(),
            org.mockito.kotlin.anyOrNull<MutableList<String>>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
        val filesCaptor = org.mockito.kotlin.argumentCaptor<MutableList<DailyMarketDataExpectedFile>>()
        Mockito.verify<DailyMarketDataExpectedFileRepository>(fileRepository)
            .saveAll<DailyMarketDataExpectedFile>(filesCaptor.capture())
        Assertions.assertThat<DailyMarketDataExpectedFile?>(filesCaptor.lastValue)
            .extracting<String?, RuntimeException?>(ThrowingExtractor { obj: DailyMarketDataExpectedFile -> obj.interval })
            .containsOnly("1h")
    }

    @Test
    fun manualAllManifestUsesTheWholeCatalogIncludingCurrentlyDelistedSymbols() {
        val runRepository: DailyMarketDataRunRepository = Mockito.mock<DailyMarketDataRunRepository>(
            DailyMarketDataRunRepository::class.java
        )
        val fileRepository: DailyMarketDataExpectedFileRepository? =
            Mockito.mock<DailyMarketDataExpectedFileRepository>(
                DailyMarketDataExpectedFileRepository::class.java
            )
        val symbolRunRepository: DailyMarketDataSymbolRunRepository = Mockito.mock<DailyMarketDataSymbolRunRepository>(
            DailyMarketDataSymbolRunRepository::class.java
        )
        val symbolRepository: MarketSymbolRepository =
            Mockito.mock<MarketSymbolRepository>(MarketSymbolRepository::class.java)
        val service = DailyKlineSourceManifestService(
            runRepository,
            fileRepository!!,
            symbolRunRepository,
            symbolRepository,
            Mockito.mock<BinanceMarketSymbolResolver>(BinanceMarketSymbolResolver::class.java),
            BinancePublicDataUrlBuilder()
        )
        val request = DailyKlineSourceCheckRequest(
            LocalDate.parse("2026-08-13"),
            java.util.List.of<MarketType>(MarketType.SPOT),
            mutableListOf<String>(),
            mutableListOf<String>("USDT"),
            mutableListOf<String>("1d"),
            12,
            18,
            3,
            Duration.ofHours(1),
            4,
            DailySymbolSelectionMode.MANUAL_ALL
        )
        val delisted = symbol(MarketType.SPOT, "OLDUSDT")
        ReflectionTestUtils.setField(delisted, "status", MarketSymbolStatus.DELISTED)
        val futureListing = symbol(MarketType.SPOT, "FUTUREUSDT")
        ReflectionTestUtils.setField(futureListing, "providerListedAt", Instant.parse("2026-08-14T00:00:00Z"))
        org.mockito.kotlin.whenever(
            runRepository.findByTargetDayAndScopeKey(
                request.targetDay,
                request.scopeKey()
            )
        )
            .thenReturn(Optional.empty<DailyMarketDataRun>())
        org.mockito.kotlin.whenever(symbolRepository.findBinanceCatalogObservationStartedAt(MarketType.SPOT.name))
            .thenReturn(Optional.of<Instant>(Instant.parse("2026-08-01T00:00:00Z")))
        org.mockito.kotlin.whenever(
            symbolRepository.findAllByExchangeAndMarketType(
                "BINANCE",
                MarketType.SPOT.name
            )
        )
            .thenReturn(java.util.List.of<MarketSymbol>(delisted, futureListing))
        org.mockito.kotlin.whenever(
            runRepository.saveAndFlush<DailyMarketDataRun>(
                org.mockito.kotlin.any<DailyMarketDataRun>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })
        org.mockito.kotlin.whenever(
            symbolRunRepository.saveAllAndFlush<DailyMarketDataSymbolRun>(
                ArgumentMatchers.anyList<DailyMarketDataSymbolRun?>()
            )
        )
            .thenAnswer(Answer { invocation: InvocationOnMock -> invocation.getArgument<Any?>(0) })

        val run = service.getOrCreate(request)

        Assertions.assertThat(run.expectedFileCount).isEqualTo(1)
        val filesCaptor = org.mockito.kotlin.argumentCaptor<MutableList<DailyMarketDataExpectedFile>>()
        Mockito.verify<DailyMarketDataExpectedFileRepository>(fileRepository)
            .saveAll<DailyMarketDataExpectedFile>(filesCaptor.capture())
        Assertions.assertThat<DailyMarketDataExpectedFile?>(filesCaptor.lastValue)
            .extracting<String?, RuntimeException?>(ThrowingExtractor { file: DailyMarketDataExpectedFile ->
                file.marketSymbol!!.symbol
            })
            .containsExactly("OLDUSDT")
        Mockito.verify<MarketSymbolRepository>(symbolRepository, Mockito.never()).findDailyCollectionCandidates(
            org.mockito.kotlin.anyOrNull<MutableList<String>>(),
            org.mockito.kotlin.anyOrNull<MutableList<String>>(),
            ArgumentMatchers.anyBoolean(),
            org.mockito.kotlin.anyOrNull<MutableList<String>>(),
            org.mockito.kotlin.anyOrNull<Instant>(),
            org.mockito.kotlin.anyOrNull<Instant>()
        )
    }

    private fun request(): DailyKlineSourceCheckRequest {
        return DailyKlineSourceCheckRequest(
            LocalDate.parse("2026-08-13"),
            java.util.List.of<MarketType>(MarketType.SPOT, MarketType.USD_M_FUTURES),
            mutableListOf<String>("BTCUSDT", "ETHUSDT"),
            mutableListOf<String>("USDT"),
            mutableListOf<String>("5m", "1h", "1d"),
            12,
            18,
            3,
            Duration.ofHours(1),
            4
        )
    }

    private fun symbol(marketType: MarketType, symbol: String): MarketSymbol {
        val marketSymbol = MarketSymbol(
            Exchange.BINANCE,
            marketType,
            symbol,
            symbol.replace("USDT", ""),
            "USDT",
            MarketSymbolStatus.TRADING
        )
        ReflectionTestUtils.setField(marketSymbol, "id", (marketType.name + symbol).hashCode().toLong())
        ReflectionTestUtils.setField(marketSymbol, "firstSeenAt", Instant.parse("2026-08-01T00:00:00Z"))
        return marketSymbol
    }
}
