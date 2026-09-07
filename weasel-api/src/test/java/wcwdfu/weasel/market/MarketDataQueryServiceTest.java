package wcwdfu.weasel.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.data.domain.Pageable;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.market.api.response.MarketCandleResponse;
import wcwdfu.weasel.market.api.response.MarketCatalogResponse;
import wcwdfu.weasel.market.api.response.MarketListingResponse;
import wcwdfu.weasel.market.candle.domain.KlineCandle;
import wcwdfu.weasel.market.candle.domain.KlineCandleId;
import wcwdfu.weasel.market.candle.domain.KlineInterval;
import wcwdfu.weasel.market.candle.domain.SourceTimeUnit;
import wcwdfu.weasel.market.candle.infra.KlineCandleRepository;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.service.MarketApiException;
import wcwdfu.weasel.market.service.MarketCatalogDefaultPolicy;
import wcwdfu.weasel.market.service.MarketDataQueryService;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;

class MarketDataQueryServiceTest {

    private final MarketSymbolRepository marketSymbolRepository = Mockito.mock(MarketSymbolRepository.class);
    private final KlineIntervalRepository intervalRepository = Mockito.mock(KlineIntervalRepository.class);
    private final KlineCandleRepository candleRepository = Mockito.mock(KlineCandleRepository.class);
    private final MarketDataQueryService service = new MarketDataQueryService(
        marketSymbolRepository,
        intervalRepository,
        candleRepository,
        new MarketCatalogDefaultPolicy()
    );

    @Test
    void catalogShouldSelectTradingBinanceUsdMBitcoinPerpetualAsDefault() {
        MarketSymbol spot = marketSymbol(MarketType.SPOT, "BTCUSDT", MarketSymbolStatus.TRADING);
        MarketSymbol perpetual = marketSymbol(
            MarketType.USD_M_FUTURES,
            "BTCUSDT",
            MarketSymbolStatus.TRADING
        );
        when(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection()))
            .thenReturn(intervals("5m"));
        when(marketSymbolRepository.findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc())
            .thenReturn(List.of(spot, perpetual));

        MarketCatalogResponse result = service.catalog();

        assertThat(result.defaultListingId()).isEqualTo(perpetual.getListingId());
        assertThat(result.symbols()).extracting(MarketListingResponse::id)
            .contains(result.defaultListingId());
        assertThat(result.symbols()).filteredOn(listing -> listing.id().equals(result.defaultListingId()))
            .singleElement()
            .satisfies(listing -> {
                assertThat(listing.status()).isEqualTo("TRADING");
                assertThat(listing.tradingSupported()).isTrue();
            });
    }

    @Test
    void catalogShouldReturnNullDefaultAndKeepDelistedListingsWhenDefaultIsNotTrading() {
        MarketSymbol delisted = marketSymbol(
            MarketType.USD_M_FUTURES,
            "BTCUSDT",
            MarketSymbolStatus.DELISTED
        );
        when(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection()))
            .thenReturn(intervals("5m"));
        when(marketSymbolRepository.findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc())
            .thenReturn(List.of(delisted));

        MarketCatalogResponse result = service.catalog();

        assertThat(result.defaultListingId()).isNull();
        assertThat(result.symbols()).singleElement().satisfies(listing -> {
            assertThat(listing.id()).isEqualTo("binance-perp-btcusdt");
            assertThat(listing.status()).isEqualTo("DELISTED");
            assertThat(listing.tradingSupported()).isFalse();
        });
    }

    @Test
    void catalogShouldReturnBinanceListingsWithSixHourTimeframe() {
        MarketSymbol symbol = marketSymbol(MarketType.SPOT, "BTCUSDT");
        when(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection()))
            .thenReturn(intervals("5m", "1h", "6h", "1d"));
        when(marketSymbolRepository.findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc())
            .thenReturn(List.of(symbol));

        MarketCatalogResponse result = service.catalog();

        assertThat(result.symbols()).hasSize(1);
        assertThat(result.symbols().get(0).id()).isEqualTo("binance-spot-btcusdt");
        assertThat(result.symbols().get(0).displayName()).isEqualTo("BTC/USDT");
        assertThat(result.symbols().get(0).dataProvider()).isEqualTo("binance");
        assertThat(result.symbols().get(0).supportedTimeframes()).containsExactly("5m", "1h", "6h", "1d");
        assertThat(result.instrumentTypes().get(0).productForm()).isEqualTo("cash");
        assertThat(result.instrumentTypes().get(0).market()).isEqualTo("spot");
    }

    @Test
    void catalogShouldFormatPerpetualListings() {
        MarketSymbol symbol = marketSymbol(MarketType.COIN_M_FUTURES, "BTCUSD");
        when(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection()))
            .thenReturn(intervals("1h"));
        when(marketSymbolRepository.findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc())
            .thenReturn(List.of(symbol));

        MarketCatalogResponse result = service.catalog();

        assertThat(result.symbols()).hasSize(1);
        assertThat(result.symbols().get(0).id()).isEqualTo("binance-coinm-perp-btcusd");
        assertThat(result.symbols().get(0).instrumentType()).isEqualTo("futures_contract");
        assertThat(result.symbols().get(0).productForm()).isEqualTo("derivative");
        assertThat(result.symbols().get(0).market()).isEqualTo("futures");
        assertThat(result.symbols().get(0).displayName()).isEqualTo("BTC/USD Perp");
    }

    @Test
    void catalogCarriesIndependentAssetInstrumentAndProductFormClassifications() {
        MarketSymbol commonStock = new MarketSymbol(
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
        );
        MarketSymbol cryptoSpot = marketSymbol(MarketType.SPOT, "BTCUSDT");
        MarketSymbol cryptoFuture = marketSymbol(MarketType.USD_M_FUTURES, "BTCUSDT");
        when(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection()))
            .thenReturn(intervals("1d"));
        when(marketSymbolRepository.findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc())
            .thenReturn(List.of(commonStock, cryptoSpot, cryptoFuture));

        List<MarketListingResponse> listings = service.catalog().symbols();

        assertThat(listings.stream().filter(listing -> "cash".equals(listing.productForm())))
            .extracting(MarketListingResponse::id)
            .containsExactlyInAnyOrder("krx-kosdaq-476060", "binance-spot-btcusdt");
        assertThat(listings.stream().filter(listing -> "equity".equals(listing.assetClass())))
            .extracting(MarketListingResponse::id)
            .containsExactly("krx-kosdaq-476060");
        assertThat(listings.stream().filter(listing -> "common_stock".equals(listing.instrumentType())))
            .extracting(MarketListingResponse::id)
            .containsExactly("krx-kosdaq-476060");
        assertThat(listings.stream().filter(listing -> "cash".equals(listing.productForm())))
            .noneMatch(listing -> "derivative".equals(listing.productForm()));
    }

    @Test
    void candlesShouldReturnCandlesInRequestedTimeRange() {
        MarketSymbol symbol = marketSymbol(MarketType.SPOT, "BTCUSDT");
        ReflectionTestUtils.setField(symbol, "id", 10L);
        when(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection()))
            .thenReturn(intervals("1h"));
        when(marketSymbolRepository.findByListingId("binance-spot-btcusdt"))
            .thenReturn(java.util.Optional.of(symbol));
        when(candleRepository.findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeBetweenOrderByIdOpenTimeAsc(
            Mockito.eq(10L),
            Mockito.eq("1h"),
            Mockito.eq(Instant.parse("2026-01-01T01:00:00Z")),
            Mockito.eq(Instant.parse("2026-01-01T02:00:00Z"))
        )).thenReturn(List.of(
            candle(symbol, "1h", "2026-01-01T01:00:00Z", "101"),
            candle(symbol, "1h", "2026-01-01T02:00:00Z", "102")
        ));

        MarketCandleResponse result = service.candles(
            "binance-spot-btcusdt",
            "1h",
            1767229200L,
            1767232800L
        );

        assertThat(result.listingId()).isEqualTo("binance-spot-btcusdt");
        assertThat(result.timeframe()).isEqualTo("1h");
        assertThat(result.candles()).extracting("time")
            .containsExactly(1767229200L, 1767232800L);
        assertThat(result.candles()).extracting("close")
            .containsExactly(new BigDecimal("101"), new BigDecimal("102"));
    }

    @Test
    void candlesShouldResolveGeneralListingIdAndPreserveKoreanSymbolLeadingZero() {
        MarketSymbol symbol = new MarketSymbol(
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
        );
        ReflectionTestUtils.setField(symbol, "id", 11L);
        when(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection()))
            .thenReturn(intervals("1d"));
        when(marketSymbolRepository.findByListingId("krx-kospi-005930"))
            .thenReturn(java.util.Optional.of(symbol));
        when(candleRepository.findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeBetweenOrderByIdOpenTimeAsc(
            Mockito.eq(11L),
            Mockito.eq("1d"),
            Mockito.any(Instant.class),
            Mockito.any(Instant.class)
        )).thenReturn(List.of());

        MarketCandleResponse result = service.candles(
            "krx-kospi-005930",
            "1d",
            1767225600L,
            1767312000L
        );

        assertThat(result.listingId()).isEqualTo("krx-kospi-005930");
        assertThat(result.symbol()).isEqualTo("005930");
        assertThat(result.exchange()).isEqualTo("KRX");
        assertThat(result.instrumentType()).isEqualTo("common_stock");
    }

    @Test
    void candlesShouldRejectUnsupportedTimeframe() {
        when(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection()))
            .thenReturn(intervals("1h"));

        assertThatThrownBy(() -> service.candles("binance-spot-btcusdt", "2h", 1767229200L, 1767232800L))
            .isInstanceOf(MarketApiException.class)
            .extracting("code")
            .isEqualTo("MARKET_TIMEFRAME_NOT_SUPPORTED");
    }

    @Test
    void candlesShouldRejectInvalidTimeRange() {
        when(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection()))
            .thenReturn(intervals("1h"));

        assertThatThrownBy(() -> service.candles("binance-spot-btcusdt", "1h", 1767232800L, 1767229200L))
            .isInstanceOf(MarketApiException.class)
            .extracting("code")
            .isEqualTo("MARKET_INVALID_REQUEST");
    }

    @Test
    void candlesShouldRejectTooLargeRange() {
        when(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection()))
            .thenReturn(intervals("1h"));

        assertThatThrownBy(() -> service.candles(
            "binance-spot-btcusdt",
            "1h",
            Instant.parse("2026-01-01T00:00:00Z").getEpochSecond(),
            Instant.parse("2026-08-01T00:00:00Z").getEpochSecond()
        ))
            .isInstanceOf(MarketApiException.class)
            .extracting("code")
            .isEqualTo("MARKET_CANDLE_RANGE_TOO_LARGE");
    }

    @Test
    void latestCandlesShouldCrossLongDataGapsAndReturnAscendingCandles() {
        MarketSymbol symbol = marketSymbol(MarketType.SPOT, "BTCUSDT");
        ReflectionTestUtils.setField(symbol, "id", 10L);
        when(intervalRepository.findByCodeInAndEnabledTrue(anyCollection()))
            .thenReturn(intervals("5m"));
        when(marketSymbolRepository.findByListingId("binance-spot-btcusdt"))
            .thenReturn(java.util.Optional.of(symbol));
        when(candleRepository
            .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                eq(10L),
                eq("5m"),
                eq(Instant.parse("2026-08-01T00:00:00Z")),
                any(Pageable.class)
            ))
            .thenReturn(List.of(
                candle(symbol, "5m", "2026-03-01T00:10:00Z", "103"),
                candle(symbol, "5m", "2026-03-01T00:05:00Z", "102"),
                candle(symbol, "5m", "2026-03-01T00:00:00Z", "101")
            ));

        MarketCandleResponse result = service.latestCandles(
            "binance-spot-btcusdt",
            "5m",
            3,
            Instant.parse("2026-08-01T00:00:00Z").getEpochSecond()
        );

        assertThat(result.candles()).extracting("time")
            .containsExactly(
                Instant.parse("2026-03-01T00:00:00Z").getEpochSecond(),
                Instant.parse("2026-03-01T00:05:00Z").getEpochSecond(),
                Instant.parse("2026-03-01T00:10:00Z").getEpochSecond()
            );
        assertThat(result.candles()).extracting("close")
            .containsExactly(new BigDecimal("101"), new BigDecimal("102"), new BigDecimal("103"));

        ArgumentCaptor<Pageable> pageableCaptor = ArgumentCaptor.forClass(Pageable.class);
        verify(candleRepository)
            .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                eq(10L),
                eq("5m"),
                eq(Instant.parse("2026-08-01T00:00:00Z")),
                pageableCaptor.capture()
            );
        assertThat(pageableCaptor.getValue().getPageSize()).isEqualTo(3);
    }

    @Test
    void latestCandlesShouldReturnAllAvailableCandlesWhenFewerThanLimitExist() {
        MarketSymbol symbol = marketSymbol(MarketType.SPOT, "BTCUSDT");
        ReflectionTestUtils.setField(symbol, "id", 10L);
        when(intervalRepository.findByCodeInAndEnabledTrue(anyCollection()))
            .thenReturn(intervals("1d"));
        when(marketSymbolRepository.findByListingId("binance-spot-btcusdt"))
            .thenReturn(java.util.Optional.of(symbol));
        when(candleRepository
            .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                eq(10L),
                eq("1d"),
                any(Instant.class),
                any(Pageable.class)
            ))
            .thenReturn(List.of(
                candle(symbol, "1d", "2026-03-02T00:00:00Z", "102"),
                candle(symbol, "1d", "2026-03-01T00:00:00Z", "101")
            ));

        MarketCandleResponse result = service.latestCandles(
            "binance-spot-btcusdt",
            "1d",
            200,
            null
        );

        assertThat(result.candles()).extracting("time")
            .containsExactly(
                Instant.parse("2026-03-01T00:00:00Z").getEpochSecond(),
                Instant.parse("2026-03-02T00:00:00Z").getEpochSecond()
            );
    }

    @Test
    void latestCandlesShouldReturnEmptyOnlyWhenNoStoredCandlesExist() {
        MarketSymbol symbol = marketSymbol(MarketType.SPOT, "BTCUSDT");
        ReflectionTestUtils.setField(symbol, "id", 10L);
        when(intervalRepository.findByCodeInAndEnabledTrue(anyCollection()))
            .thenReturn(intervals("5m"));
        when(marketSymbolRepository.findByListingId("binance-spot-btcusdt"))
            .thenReturn(java.util.Optional.of(symbol));
        when(candleRepository
            .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                eq(10L),
                eq("5m"),
                any(Instant.class),
                any(Pageable.class)
            ))
            .thenReturn(List.of());

        MarketCandleResponse result = service.latestCandles(
            "binance-spot-btcusdt",
            "5m",
            200,
            null
        );

        assertThat(result.candles()).isEmpty();
    }

    @Test
    void latestCandlesShouldDeduplicateTimesAndNeverExceedLimit() {
        MarketSymbol symbol = marketSymbol(MarketType.SPOT, "BTCUSDT");
        ReflectionTestUtils.setField(symbol, "id", 10L);
        when(intervalRepository.findByCodeInAndEnabledTrue(anyCollection()))
            .thenReturn(intervals("5m"));
        when(marketSymbolRepository.findByListingId("binance-spot-btcusdt"))
            .thenReturn(java.util.Optional.of(symbol));
        when(candleRepository
            .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                eq(10L),
                eq("5m"),
                any(Instant.class),
                any(Pageable.class)
            ))
            .thenReturn(List.of(
                candle(symbol, "5m", "2026-03-01T00:15:00Z", "104"),
                candle(symbol, "5m", "2026-03-01T00:10:00Z", "103"),
                candle(symbol, "5m", "2026-03-01T00:10:00Z", "999"),
                candle(symbol, "5m", "2026-03-01T00:05:00Z", "102")
            ));

        MarketCandleResponse result = service.latestCandles(
            "binance-spot-btcusdt",
            "5m",
            3,
            null
        );

        assertThat(result.candles()).hasSize(3);
        assertThat(result.candles()).extracting("time")
            .containsExactly(
                Instant.parse("2026-03-01T00:05:00Z").getEpochSecond(),
                Instant.parse("2026-03-01T00:10:00Z").getEpochSecond(),
                Instant.parse("2026-03-01T00:15:00Z").getEpochSecond()
            );
    }

    @Test
    void latestCandlesShouldRejectMissingOrOutOfRangeLimit() {
        assertThatThrownBy(() -> service.latestCandles("binance-spot-btcusdt", "5m", null, null))
            .isInstanceOf(MarketApiException.class)
            .extracting("code")
            .isEqualTo("MARKET_INVALID_REQUEST");
        assertThatThrownBy(() -> service.latestCandles("binance-spot-btcusdt", "5m", 0, null))
            .isInstanceOf(MarketApiException.class)
            .extracting("code")
            .isEqualTo("MARKET_INVALID_REQUEST");
        assertThatThrownBy(() -> service.latestCandles("binance-spot-btcusdt", "5m", 5_001, null))
            .isInstanceOf(MarketApiException.class)
            .extracting("code")
            .isEqualTo("MARKET_INVALID_REQUEST");
    }

    @Test
    void latestCandlesShouldRejectUnsupportedTimeframeAndUnknownListing() {
        when(intervalRepository.findByCodeInAndEnabledTrue(anyCollection()))
            .thenReturn(intervals("1h"));

        assertThatThrownBy(() -> service.latestCandles("binance-spot-btcusdt", "2h", 200, null))
            .isInstanceOf(MarketApiException.class)
            .extracting("code")
            .isEqualTo("MARKET_TIMEFRAME_NOT_SUPPORTED");

        when(marketSymbolRepository.findByListingId("missing-listing"))
            .thenReturn(java.util.Optional.empty());
        assertThatThrownBy(() -> service.latestCandles("missing-listing", "1h", 200, null))
            .isInstanceOf(MarketApiException.class)
            .extracting("code")
            .isEqualTo("MARKET_SYMBOL_NOT_FOUND");
    }

    private List<KlineInterval> intervals(String... codes) {
        return java.util.Arrays.stream(codes)
            .map(code -> new KlineInterval(code, 60, true))
            .toList();
    }

    @Test
    @SuppressWarnings("unchecked")
    void catalogIncludesMonthAndYearAfterWeek() {
        when(intervalRepository.findByCodeInAndEnabledTrue(anyCollection()))
            .thenReturn(List.of(new KlineInterval("1y", null, true), new KlineInterval("1M", null, true),
                new KlineInterval("1w", 10080, true)));
        when(marketSymbolRepository.findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc())
            .thenReturn(List.of(marketSymbol(MarketType.SPOT, "BTCUSDT")));
        assertThat(service.catalog().symbols().getFirst().supportedTimeframes()).containsExactly("1w", "1M", "1y");
        ArgumentCaptor<java.util.Collection<String>> codes = ArgumentCaptor.forClass(java.util.Collection.class);
        verify(intervalRepository).findByCodeInAndEnabledTrue(codes.capture());
        assertThat(codes.getValue()).contains("1M", "1y");
    }

    @Test
    void rangeAndLatestQueriesAcceptCalendarIntervalsWithoutFixedDuration() {
        MarketSymbol symbol = marketSymbol(MarketType.SPOT, "BTCUSDT");
        ReflectionTestUtils.setField(symbol, "id", 10L);
        when(intervalRepository.findByCodeInAndEnabledTrue(anyCollection()))
            .thenReturn(List.of(new KlineInterval("1M", null, true), new KlineInterval("1y", null, true)));
        when(marketSymbolRepository.findByListingId("binance-spot-btcusdt"))
            .thenReturn(java.util.Optional.of(symbol));
        for (String code : List.of("1M", "1y")) {
            when(candleRepository.findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeBetweenOrderByIdOpenTimeAsc(
                eq(10L), eq(code), any(), any())).thenReturn(List.of(candle(symbol, code, "2024-01-01T00:00:00Z", "102")));
            assertThat(service.candles("binance-spot-btcusdt", code,
                Instant.parse("2024-01-01T00:00:00Z").getEpochSecond(),
                Instant.parse("2024-12-31T23:59:59Z").getEpochSecond()).candles()).hasSize(1);
            when(candleRepository.findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                eq(10L), eq(code), any(), any())).thenReturn(List.of(candle(symbol, code, "2024-01-01T00:00:00Z", "102")));
            assertThat(service.latestCandles("binance-spot-btcusdt", code, 100, null).candles()).hasSize(1);
        }
    }

    @Test
    void calendarRangeLimitCountsActualMonthsAndYears() {
        when(intervalRepository.findByCodeInAndEnabledTrue(anyCollection()))
            .thenReturn(List.of(new KlineInterval("1M", null, true), new KlineInterval("1y", null, true)));
        Instant start = Instant.parse("2000-01-01T00:00:00Z");
        for (String code : List.of("1M", "1y")) {
            var end = code.equals("1M") ? start.atZone(java.time.ZoneOffset.UTC).plusMonths(5000)
                : start.atZone(java.time.ZoneOffset.UTC).plusYears(5000);
            assertThatThrownBy(() -> service.candles("binance-spot-btcusdt", code,
                start.getEpochSecond(), end.toEpochSecond()))
                .isInstanceOf(MarketApiException.class).extracting("code").isEqualTo("MARKET_CANDLE_RANGE_TOO_LARGE");
        }
    }

    private MarketSymbol marketSymbol(MarketType marketType, String symbol) {
        return marketSymbol(marketType, symbol, MarketSymbolStatus.UNKNOWN);
    }

    private MarketSymbol marketSymbol(
        MarketType marketType,
        String symbol,
        MarketSymbolStatus status
    ) {
        return new MarketSymbol(
            Exchange.BINANCE,
            marketType,
            symbol,
            null,
            null,
            status
        );
    }

    private KlineCandle candle(MarketSymbol symbol, String interval, String openTime, String closePrice) {
        Instant open = Instant.parse(openTime);
        return new KlineCandle(
            new KlineCandleId(symbol.getId(), interval, open),
            symbol,
            open.plusSeconds(3599),
            open.toEpochMilli(),
            open.plusSeconds(3599).toEpochMilli(),
            SourceTimeUnit.MILLISECONDS,
            new BigDecimal("100"),
            new BigDecimal("110"),
            new BigDecimal("90"),
            new BigDecimal(closePrice),
            new BigDecimal("1000"),
            null,
            null,
            null,
            null,
            (MarketDataFile) null
        );
    }
}
