package wcwdfu.weasel.market

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.springframework.data.domain.Pageable
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.market.api.response.MarketCandleDataResponse
import wcwdfu.weasel.market.api.response.MarketListingResponse
import wcwdfu.weasel.market.candle.domain.KlineCandle
import wcwdfu.weasel.market.candle.domain.KlineCandleId
import wcwdfu.weasel.market.candle.domain.KlineInterval
import wcwdfu.weasel.market.candle.domain.SourceTimeUnit
import wcwdfu.weasel.market.candle.infra.KlineCandleRepository
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.service.MarketApiException
import wcwdfu.weasel.market.service.MarketCatalogDefaultPolicy
import wcwdfu.weasel.market.service.MarketDataQueryService
import wcwdfu.weasel.market.symbol.domain.Exchange
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus
import wcwdfu.weasel.market.symbol.domain.MarketType
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneOffset
import java.util.*
import java.util.function.Predicate

class MarketDataQueryServiceTest {
    private val marketSymbolRepository: MarketSymbolRepository = Mockito.mock<MarketSymbolRepository>(
        MarketSymbolRepository::class.java
    )
    private val intervalRepository: KlineIntervalRepository = Mockito.mock<KlineIntervalRepository>(
        KlineIntervalRepository::class.java
    )
    private val candleRepository: KlineCandleRepository =
        Mockito.mock<KlineCandleRepository>(KlineCandleRepository::class.java)
    private val service = MarketDataQueryService(
        marketSymbolRepository,
        intervalRepository,
        candleRepository,
        MarketCatalogDefaultPolicy()
    )

    @ParameterizedTest
    @ValueSource(longs = [-210866803200L, 9224318015999L])
    fun finiteDatabaseTimestampBoundariesRemainQueryable(epochSeconds: Long) {
        val symbol = marketSymbol(MarketType.SPOT, "BTCUSDT")
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(org.mockito.kotlin.any()))
            .thenReturn(intervals("5m"))
        org.mockito.kotlin.whenever(marketSymbolRepository.findByListingId("binance-spot-btcusdt"))
            .thenReturn(Optional.of(symbol))

        Assertions.assertThat(service.candles("binance-spot-btcusdt", "5m", epochSeconds, epochSeconds).candles).isEmpty()
        Assertions.assertThat(service.latestCandles("binance-spot-btcusdt", "5m", 1, epochSeconds).candles).isEmpty()
    }

    @Test
    fun catalogShouldSelectTradingBinanceUsdMBitcoinPerpetualAsDefault() {
        val spot = marketSymbol(MarketType.SPOT, "BTCUSDT", MarketSymbolStatus.TRADING)
        val perpetual = marketSymbol(
            MarketType.USD_M_FUTURES,
            "BTCUSDT",
            MarketSymbolStatus.TRADING
        )
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection<String?>()))
            .thenReturn(intervals("5m"))
        org.mockito.kotlin.whenever(marketSymbolRepository.findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc())
            .thenReturn(java.util.List.of<MarketSymbol>(spot, perpetual))

        val result = service.catalog()

        Assertions.assertThat(result.defaultListingId).isEqualTo(perpetual.listingId)
        Assertions.assertThat<MarketListingResponse?>(result.symbols)
            .extracting<String?, RuntimeException?>(MarketListingResponse::id)
            .contains(result.defaultListingId)
        Assertions.assertThat<MarketListingResponse?>(result.symbols)
            .filteredOn(Predicate { listing: MarketListingResponse -> listing.id == result.defaultListingId })
            .singleElement()
            .satisfies(ThrowingConsumer { listing: MarketListingResponse ->
                Assertions.assertThat(listing.status).isEqualTo("TRADING")
                Assertions.assertThat(listing.tradingSupported).isTrue()
            })
    }

    @Test
    fun catalogShouldReturnNullDefaultAndKeepDelistedListingsWhenDefaultIsNotTrading() {
        val delisted = marketSymbol(
            MarketType.USD_M_FUTURES,
            "BTCUSDT",
            MarketSymbolStatus.DELISTED
        )
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection<String?>()))
            .thenReturn(intervals("5m"))
        org.mockito.kotlin.whenever(marketSymbolRepository.findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc())
            .thenReturn(java.util.List.of<MarketSymbol>(delisted))

        val result = service.catalog()

        Assertions.assertThat(result.defaultListingId).isNull()
        Assertions.assertThat<MarketListingResponse?>(result.symbols).singleElement()
            .satisfies(ThrowingConsumer { listing: MarketListingResponse ->
                Assertions.assertThat(listing.id).isEqualTo("binance-perp-btcusdt")
                Assertions.assertThat(listing.status).isEqualTo("DELISTED")
                Assertions.assertThat(listing.tradingSupported).isFalse()
            })
    }

    @Test
    fun catalogShouldReturnBinanceListingsWithSixHourTimeframe() {
        val symbol = marketSymbol(MarketType.SPOT, "BTCUSDT")
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection<String?>()))
            .thenReturn(intervals("5m", "1h", "6h", "1d"))
        org.mockito.kotlin.whenever(marketSymbolRepository.findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc())
            .thenReturn(java.util.List.of<MarketSymbol>(symbol))

        val result = service.catalog()

        Assertions.assertThat<MarketListingResponse?>(result.symbols).hasSize(1)
        Assertions.assertThat(result.symbols!!.get(0).id).isEqualTo("binance-spot-btcusdt")
        Assertions.assertThat(result.symbols.get(0).displayName).isEqualTo("BTC/USDT")
        Assertions.assertThat(result.symbols.get(0).dataProvider).isEqualTo("binance")
        Assertions.assertThat<String?>(result.symbols.get(0).supportedTimeframes)
            .containsExactly("5m", "1h", "6h", "1d")
        Assertions.assertThat(result.instrumentTypes!!.get(0).productForm).isEqualTo("cash")
        Assertions.assertThat(result.instrumentTypes.get(0).market).isEqualTo("spot")
    }

    @Test
    fun catalogShouldFormatPerpetualListings() {
        val symbol = marketSymbol(MarketType.COIN_M_FUTURES, "BTCUSD")
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection<String?>()))
            .thenReturn(intervals("1h"))
        org.mockito.kotlin.whenever(marketSymbolRepository.findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc())
            .thenReturn(java.util.List.of<MarketSymbol>(symbol))

        val result = service.catalog()

        Assertions.assertThat<MarketListingResponse?>(result.symbols).hasSize(1)
        Assertions.assertThat(result.symbols!!.get(0).id).isEqualTo("binance-coinm-perp-btcusd")
        Assertions.assertThat(result.symbols.get(0).instrumentType).isEqualTo("futures_contract")
        Assertions.assertThat(result.symbols.get(0).productForm).isEqualTo("derivative")
        Assertions.assertThat(result.symbols.get(0).market).isEqualTo("futures")
        Assertions.assertThat(result.symbols.get(0).displayName).isEqualTo("BTC/USD Perp")
    }

    @Test
    fun catalogCarriesIndependentAssetInstrumentAndProductFormClassifications() {
        val commonStock = MarketSymbol(
            "krx-kosdaq-476060",
            "476060",
            "온코닉테라퓨틱스",
            "equity",
            "KRX",
            "KOSDAQ",
            "common_stock",
            "cash",
            null,
            "KRW",
            null,
            null,
            MarketSymbolStatus.TRADING
        )
        val cryptoSpot = marketSymbol(MarketType.SPOT, "BTCUSDT")
        val cryptoFuture = marketSymbol(MarketType.USD_M_FUTURES, "BTCUSDT")
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection<String?>()))
            .thenReturn(intervals("1d"))
        org.mockito.kotlin.whenever(marketSymbolRepository.findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc())
            .thenReturn(java.util.List.of<MarketSymbol>(commonStock, cryptoSpot, cryptoFuture))

        val listings = service.catalog().symbols

        Assertions.assertThat<MarketListingResponse?>(
            listings!!.stream().filter { listing: MarketListingResponse -> "cash" == listing.productForm })
            .extracting<String?, RuntimeException?>(MarketListingResponse::id)
            .containsExactlyInAnyOrder("krx-kosdaq-476060", "binance-spot-btcusdt")
        Assertions.assertThat<MarketListingResponse?>(
            listings.stream().filter { listing: MarketListingResponse -> "equity" == listing.assetClass })
            .extracting<String?, RuntimeException?>(MarketListingResponse::id)
            .containsExactly("krx-kosdaq-476060")
        Assertions.assertThat<MarketListingResponse?>(
            listings.stream().filter { listing: MarketListingResponse -> "common_stock" == listing.instrumentType })
            .extracting<String?, RuntimeException?>(MarketListingResponse::id)
            .containsExactly("krx-kosdaq-476060")
        Assertions.assertThat<MarketListingResponse?>(
            listings.stream().filter { listing: MarketListingResponse -> "cash" == listing.productForm })
            .noneMatch(Predicate { listing: MarketListingResponse -> "derivative" == listing.productForm })
    }

    @Test
    fun candlesShouldReturnCandlesInRequestedTimeRange() {
        val symbol = marketSymbol(MarketType.SPOT, "BTCUSDT")
        ReflectionTestUtils.setField(symbol, "id", 10L)
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection<String?>()))
            .thenReturn(intervals("1h"))
        org.mockito.kotlin.whenever(marketSymbolRepository.findByListingId("binance-spot-btcusdt"))
            .thenReturn(Optional.of<MarketSymbol>(symbol))
        org.mockito.kotlin.whenever(
            candleRepository.findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeBetweenOrderByIdOpenTimeAsc(
                org.mockito.kotlin.eq(10L),
                org.mockito.kotlin.eq("1h"),
                org.mockito.kotlin.eq(Instant.parse("2026-01-01T01:00:00Z")),
                org.mockito.kotlin.eq(Instant.parse("2026-01-01T02:00:00Z"))
            )
        ).thenReturn(
            java.util.List.of<KlineCandle>(
                candle(symbol, "1h", "2026-01-01T01:00:00Z", "101"),
                candle(symbol, "1h", "2026-01-01T02:00:00Z", "102")
            )
        )

        val result = service.candles(
            "binance-spot-btcusdt",
            "1h",
            1767229200L,
            1767232800L
        )

        Assertions.assertThat(result.listingId).isEqualTo("binance-spot-btcusdt")
        Assertions.assertThat(result.timeframe).isEqualTo("1h")
        Assertions.assertThat<MarketCandleDataResponse?>(result.candles).extracting("time")
            .containsExactly(1767229200L, 1767232800L)
        Assertions.assertThat<MarketCandleDataResponse?>(result.candles).extracting("close")
            .containsExactly(BigDecimal("101"), BigDecimal("102"))
    }

    @Test
    fun candlesShouldResolveGeneralListingIdAndPreserveKoreanSymbolLeadingZero() {
        val symbol = MarketSymbol(
            "krx-kospi-005930",
            "005930",
            "삼성전자",
            "equity",
            "KRX",
            "KOSPI",
            "common_stock",
            "cash",
            null,
            "KRW",
            null,
            null,
            MarketSymbolStatus.TRADING
        )
        ReflectionTestUtils.setField(symbol, "id", 11L)
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection<String?>()))
            .thenReturn(intervals("1d"))
        org.mockito.kotlin.whenever(marketSymbolRepository.findByListingId("krx-kospi-005930"))
            .thenReturn(Optional.of<MarketSymbol>(symbol))
        org.mockito.kotlin.whenever(
            candleRepository.findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeBetweenOrderByIdOpenTimeAsc(
                org.mockito.kotlin.eq(11L),
                org.mockito.kotlin.eq("1d"),
                org.mockito.kotlin.any<Instant>(),
                org.mockito.kotlin.any<Instant>()
            )
        ).thenReturn(mutableListOf<KlineCandle>())

        val result = service.candles(
            "krx-kospi-005930",
            "1d",
            1767225600L,
            1767312000L
        )

        Assertions.assertThat(result.listingId).isEqualTo("krx-kospi-005930")
        Assertions.assertThat(result.symbol).isEqualTo("005930")
        Assertions.assertThat(result.exchange).isEqualTo("KRX")
        Assertions.assertThat(result.instrumentType).isEqualTo("common_stock")
    }

    @Test
    fun candlesShouldRejectUnsupportedTimeframe() {
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection<String?>()))
            .thenReturn(intervals("1h"))

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.candles(
                "binance-spot-btcusdt",
                "2h",
                1767229200L,
                1767232800L
            )
        })
            .isInstanceOf(MarketApiException::class.java)
            .extracting("code")
            .isEqualTo("MARKET_TIMEFRAME_NOT_SUPPORTED")
    }

    @Test
    fun candlesShouldRejectInvalidTimeRange() {
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection<String?>()))
            .thenReturn(intervals("1h"))

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.candles(
                "binance-spot-btcusdt",
                "1h",
                1767232800L,
                1767229200L
            )
        })
            .isInstanceOf(MarketApiException::class.java)
            .extracting("code")
            .isEqualTo("MARKET_INVALID_REQUEST")
    }

    @Test
    fun candlesShouldRejectTooLargeRange() {
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection<String?>()))
            .thenReturn(intervals("1h"))

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.candles(
                "binance-spot-btcusdt",
                "1h",
                Instant.parse("2026-01-01T00:00:00Z").getEpochSecond(),
                Instant.parse("2026-08-01T00:00:00Z").getEpochSecond()
            )
        })
            .isInstanceOf(MarketApiException::class.java)
            .extracting("code")
            .isEqualTo("MARKET_CANDLE_RANGE_TOO_LARGE")
    }

    @Test
    fun latestCandlesShouldCrossLongDataGapsAndReturnAscendingCandles() {
        val symbol = marketSymbol(MarketType.SPOT, "BTCUSDT")
        ReflectionTestUtils.setField(symbol, "id", 10L)
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(ArgumentMatchers.anyCollection<String?>()))
            .thenReturn(intervals("5m"))
        org.mockito.kotlin.whenever(marketSymbolRepository.findByListingId("binance-spot-btcusdt"))
            .thenReturn(Optional.of<MarketSymbol>(symbol))
        org.mockito.kotlin.whenever(
            candleRepository
                .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                    org.mockito.kotlin.eq(10L),
                    org.mockito.kotlin.eq("5m"),
                    org.mockito.kotlin.eq(Instant.parse("2026-08-01T00:00:00Z")),
                    org.mockito.kotlin.any<Pageable>()
                )
        )
            .thenReturn(
                java.util.List.of<KlineCandle>(
                    candle(symbol, "5m", "2026-03-01T00:10:00Z", "103"),
                    candle(symbol, "5m", "2026-03-01T00:05:00Z", "102"),
                    candle(symbol, "5m", "2026-03-01T00:00:00Z", "101")
                )
            )

        val result = service.latestCandles(
            "binance-spot-btcusdt",
            "5m",
            3,
            Instant.parse("2026-08-01T00:00:00Z").getEpochSecond()
        )

        Assertions.assertThat<MarketCandleDataResponse?>(result.candles).extracting("time")
            .containsExactly(
                Instant.parse("2026-03-01T00:00:00Z").getEpochSecond(),
                Instant.parse("2026-03-01T00:05:00Z").getEpochSecond(),
                Instant.parse("2026-03-01T00:10:00Z").getEpochSecond()
            )
        Assertions.assertThat<MarketCandleDataResponse?>(result.candles).extracting("close")
            .containsExactly(BigDecimal("101"), BigDecimal("102"), BigDecimal("103"))

        val pageableCaptor = org.mockito.kotlin.argumentCaptor<Pageable>()
        Mockito.verify<KlineCandleRepository>(candleRepository)
            .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                org.mockito.kotlin.eq(10L),
                org.mockito.kotlin.eq("5m"),
                org.mockito.kotlin.eq(Instant.parse("2026-08-01T00:00:00Z")),
                pageableCaptor.capture()
            )
        Assertions.assertThat(pageableCaptor.lastValue.pageSize).isEqualTo(3)
    }

    @Test
    fun latestCandlesShouldReturnAllAvailableCandlesWhenFewerThanLimitExist() {
        val symbol = marketSymbol(MarketType.SPOT, "BTCUSDT")
        ReflectionTestUtils.setField(symbol, "id", 10L)
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(ArgumentMatchers.anyCollection<String?>()))
            .thenReturn(intervals("1d"))
        org.mockito.kotlin.whenever(marketSymbolRepository.findByListingId("binance-spot-btcusdt"))
            .thenReturn(Optional.of<MarketSymbol>(symbol))
        org.mockito.kotlin.whenever(
            candleRepository
                .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                    org.mockito.kotlin.eq(10L),
                    org.mockito.kotlin.eq("1d"),
                    org.mockito.kotlin.any<Instant>(),
                    org.mockito.kotlin.any<Pageable>()
                )
        )
            .thenReturn(
                java.util.List.of<KlineCandle>(
                    candle(symbol, "1d", "2026-03-02T00:00:00Z", "102"),
                    candle(symbol, "1d", "2026-03-01T00:00:00Z", "101")
                )
            )

        val result = service.latestCandles(
            "binance-spot-btcusdt",
            "1d",
            200,
            null
        )

        Assertions.assertThat<MarketCandleDataResponse?>(result.candles).extracting("time")
            .containsExactly(
                Instant.parse("2026-03-01T00:00:00Z").getEpochSecond(),
                Instant.parse("2026-03-02T00:00:00Z").getEpochSecond()
            )
    }

    @Test
    fun latestCandlesShouldReturnEmptyOnlyWhenNoStoredCandlesExist() {
        val symbol = marketSymbol(MarketType.SPOT, "BTCUSDT")
        ReflectionTestUtils.setField(symbol, "id", 10L)
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(ArgumentMatchers.anyCollection<String?>()))
            .thenReturn(intervals("5m"))
        org.mockito.kotlin.whenever(marketSymbolRepository.findByListingId("binance-spot-btcusdt"))
            .thenReturn(Optional.of<MarketSymbol>(symbol))
        org.mockito.kotlin.whenever(
            candleRepository
                .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                    org.mockito.kotlin.eq(10L),
                    org.mockito.kotlin.eq("5m"),
                    org.mockito.kotlin.any<Instant>(),
                    org.mockito.kotlin.any<Pageable>()
                )
        )
            .thenReturn(mutableListOf<KlineCandle>())

        val result = service.latestCandles(
            "binance-spot-btcusdt",
            "5m",
            200,
            null
        )

        Assertions.assertThat<MarketCandleDataResponse?>(result.candles).isEmpty()
    }

    @Test
    fun latestCandlesShouldDeduplicateTimesAndNeverExceedLimit() {
        val symbol = marketSymbol(MarketType.SPOT, "BTCUSDT")
        ReflectionTestUtils.setField(symbol, "id", 10L)
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(ArgumentMatchers.anyCollection<String?>()))
            .thenReturn(intervals("5m"))
        org.mockito.kotlin.whenever(marketSymbolRepository.findByListingId("binance-spot-btcusdt"))
            .thenReturn(Optional.of<MarketSymbol>(symbol))
        org.mockito.kotlin.whenever(
            candleRepository
                .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                    org.mockito.kotlin.eq(10L),
                    org.mockito.kotlin.eq("5m"),
                    org.mockito.kotlin.any<Instant>(),
                    org.mockito.kotlin.any<Pageable>()
                )
        )
            .thenReturn(
                java.util.List.of<KlineCandle>(
                    candle(symbol, "5m", "2026-03-01T00:15:00Z", "104"),
                    candle(symbol, "5m", "2026-03-01T00:10:00Z", "103"),
                    candle(symbol, "5m", "2026-03-01T00:10:00Z", "999"),
                    candle(symbol, "5m", "2026-03-01T00:05:00Z", "102")
                )
            )

        val result = service.latestCandles(
            "binance-spot-btcusdt",
            "5m",
            3,
            null
        )

        Assertions.assertThat<MarketCandleDataResponse?>(result.candles).hasSize(3)
        Assertions.assertThat<MarketCandleDataResponse?>(result.candles).extracting("time")
            .containsExactly(
                Instant.parse("2026-03-01T00:05:00Z").getEpochSecond(),
                Instant.parse("2026-03-01T00:10:00Z").getEpochSecond(),
                Instant.parse("2026-03-01T00:15:00Z").getEpochSecond()
            )
    }

    @Test
    fun latestCandlesShouldRejectMissingOrOutOfRangeLimit() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            service.latestCandles(
                "binance-spot-btcusdt",
                "5m",
                null,
                null
            )
        })
            .isInstanceOf(MarketApiException::class.java)
            .extracting("code")
            .isEqualTo("MARKET_INVALID_REQUEST")
        Assertions.assertThatThrownBy(ThrowingCallable { service.latestCandles("binance-spot-btcusdt", "5m", 0, null) })
            .isInstanceOf(MarketApiException::class.java)
            .extracting("code")
            .isEqualTo("MARKET_INVALID_REQUEST")
        Assertions.assertThatThrownBy(ThrowingCallable {
            service.latestCandles(
                "binance-spot-btcusdt",
                "5m",
                5001,
                null
            )
        })
            .isInstanceOf(MarketApiException::class.java)
            .extracting("code")
            .isEqualTo("MARKET_INVALID_REQUEST")
    }

    @Test
    fun latestCandlesShouldRejectUnsupportedTimeframeAndUnknownListing() {
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(ArgumentMatchers.anyCollection<String?>()))
            .thenReturn(intervals("1h"))

        Assertions.assertThatThrownBy(ThrowingCallable {
            service.latestCandles(
                "binance-spot-btcusdt",
                "2h",
                200,
                null
            )
        })
            .isInstanceOf(MarketApiException::class.java)
            .extracting("code")
            .isEqualTo("MARKET_TIMEFRAME_NOT_SUPPORTED")

        org.mockito.kotlin.whenever(marketSymbolRepository.findByListingId("missing-listing"))
            .thenReturn(Optional.empty<MarketSymbol>())
        Assertions.assertThatThrownBy(ThrowingCallable { service.latestCandles("missing-listing", "1h", 200, null) })
            .isInstanceOf(MarketApiException::class.java)
            .extracting("code")
            .isEqualTo("MARKET_SYMBOL_NOT_FOUND")
    }

    private fun intervals(vararg codes: String?): MutableList<KlineInterval> {
        return Arrays.stream<String?>(codes)
            .map<KlineInterval> { code: String -> KlineInterval(code, 60, true) }
            .toList()
    }

    @Test
    fun catalogIncludesMonthAndYearAfterWeek() {
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(ArgumentMatchers.anyCollection<String?>()))
            .thenReturn(
                java.util.List.of<KlineInterval>(
                    KlineInterval("1y", null, true), KlineInterval("1M", null, true),
                    KlineInterval("1w", 10080, true)
                )
            )
        org.mockito.kotlin.whenever(marketSymbolRepository.findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc())
            .thenReturn(java.util.List.of<MarketSymbol>(marketSymbol(MarketType.SPOT, "BTCUSDT")))
        Assertions.assertThat<String?>(service.catalog().symbols!!.first().supportedTimeframes)
            .containsExactly("1w", "1M", "1y")
        val codes =
            org.mockito.kotlin.argumentCaptor<MutableCollection<String>>()
        Mockito.verify<KlineIntervalRepository>(intervalRepository).findByCodeInAndEnabledTrue(codes.capture())
        Assertions.assertThat<String?>(codes.lastValue).contains("1M", "1y")
    }

    @Test
    fun rangeAndLatestQueriesAcceptCalendarIntervalsWithoutFixedDuration() {
        val symbol = marketSymbol(MarketType.SPOT, "BTCUSDT")
        ReflectionTestUtils.setField(symbol, "id", 10L)
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(ArgumentMatchers.anyCollection<String?>()))
            .thenReturn(java.util.List.of<KlineInterval>(KlineInterval("1M", null, true), KlineInterval("1y", null, true)))
        org.mockito.kotlin.whenever(marketSymbolRepository.findByListingId("binance-spot-btcusdt"))
            .thenReturn(Optional.of<MarketSymbol>(symbol))
        for (code in mutableListOf<String>("1M", "1y")) {
            org.mockito.kotlin.whenever(
                candleRepository.findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeBetweenOrderByIdOpenTimeAsc(
                    org.mockito.kotlin.eq(10L),
                    org.mockito.kotlin.eq(code),
                    org.mockito.kotlin.anyOrNull<Instant>(),
                    org.mockito.kotlin.anyOrNull<Instant>()
                )
            ).thenReturn(
                java.util.List.of<KlineCandle>(candle(symbol, code, "2024-01-01T00:00:00Z", "102"))
            )
            Assertions.assertThat<MarketCandleDataResponse?>(
                service.candles(
                    "binance-spot-btcusdt", code,
                    Instant.parse("2024-01-01T00:00:00Z").getEpochSecond(),
                    Instant.parse("2024-12-31T23:59:59Z").getEpochSecond()
                ).candles
            ).hasSize(1)
            org.mockito.kotlin.whenever(
                candleRepository.findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                    org.mockito.kotlin.eq(10L),
                    org.mockito.kotlin.eq(code),
                    org.mockito.kotlin.anyOrNull<Instant>(),
                    org.mockito.kotlin.anyOrNull<Pageable>()
                )
            ).thenReturn(
                java.util.List.of<KlineCandle>(candle(symbol, code, "2024-01-01T00:00:00Z", "102"))
            )
            Assertions.assertThat<MarketCandleDataResponse?>(
                service.latestCandles(
                    "binance-spot-btcusdt",
                    code,
                    100,
                    null
                ).candles
            ).hasSize(1)
        }
    }

    @Test
    fun calendarRangeLimitCountsActualMonthsAndYears() {
        org.mockito.kotlin.whenever(intervalRepository.findByCodeInAndEnabledTrue(ArgumentMatchers.anyCollection<String?>()))
            .thenReturn(java.util.List.of<KlineInterval>(KlineInterval("1M", null, true), KlineInterval("1y", null, true)))
        val start = Instant.parse("2000-01-01T00:00:00Z")
        for (code in mutableListOf<String>("1M", "1y")) {
            val end = if (code == "1M")
                start.atZone(ZoneOffset.UTC).plusMonths(5000)
            else
                start.atZone(ZoneOffset.UTC).plusYears(5000)
            Assertions.assertThatThrownBy(ThrowingCallable {
                service.candles(
                    "binance-spot-btcusdt", code,
                    start.getEpochSecond(), end.toEpochSecond()
                )
            })
                .isInstanceOf(MarketApiException::class.java).extracting("code")
                .isEqualTo("MARKET_CANDLE_RANGE_TOO_LARGE")
        }
    }

    private fun marketSymbol(
        marketType: MarketType?,
        symbol: String?,
        status: MarketSymbolStatus? = MarketSymbolStatus.UNKNOWN
    ): MarketSymbol {
        return MarketSymbol(
            Exchange.BINANCE,
            marketType!!,
            symbol!!,
            null,
            null,
            status!!
        )
    }

    private fun candle(symbol: MarketSymbol, interval: String?, openTime: String, closePrice: String): KlineCandle {
        val open = Instant.parse(openTime)
        return KlineCandle(
            KlineCandleId(symbol.id, interval, open),
            symbol,
            open.plusSeconds(3599),
            open.toEpochMilli(),
            open.plusSeconds(3599).toEpochMilli(),
            SourceTimeUnit.MILLISECONDS,
            BigDecimal("100"),
            BigDecimal("110"),
            BigDecimal("90"),
            BigDecimal(closePrice),
            BigDecimal("1000"),
            null,
            null,
            null,
            null,
            null as MarketDataFile?
        )
    }
}
