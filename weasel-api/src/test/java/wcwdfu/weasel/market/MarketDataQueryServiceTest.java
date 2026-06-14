package wcwdfu.weasel.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.market.api.response.MarketCandleResponse;
import wcwdfu.weasel.market.api.response.MarketCatalogResponse;
import wcwdfu.weasel.market.candle.domain.KlineCandle;
import wcwdfu.weasel.market.candle.domain.KlineCandleId;
import wcwdfu.weasel.market.candle.domain.KlineInterval;
import wcwdfu.weasel.market.candle.domain.SourceTimeUnit;
import wcwdfu.weasel.market.candle.infra.KlineCandleRepository;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.service.MarketApiException;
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
        candleRepository
    );

    @Test
    void catalogShouldReturnBinanceListingsWithSixHourTimeframe() {
        MarketSymbol symbol = marketSymbol(MarketType.SPOT, "BTCUSDT");
        when(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection()))
            .thenReturn(intervals("5m", "1h", "6h", "1d"));
        when(marketSymbolRepository.findByExchangeOrderByMarketTypeAscSymbolAsc(Exchange.BINANCE))
            .thenReturn(List.of(symbol));

        MarketCatalogResponse result = service.catalog();

        assertThat(result.symbols()).hasSize(1);
        assertThat(result.symbols().get(0).id()).isEqualTo("binance-spot-btcusdt");
        assertThat(result.symbols().get(0).displayName()).isEqualTo("BTC/USDT");
        assertThat(result.symbols().get(0).dataProvider()).isEqualTo("binance");
        assertThat(result.symbols().get(0).supportedTimeframes()).containsExactly("5m", "1h", "6h", "1d");
    }

    @Test
    void catalogShouldFormatPerpetualListings() {
        MarketSymbol symbol = marketSymbol(MarketType.COIN_M_FUTURES, "BTCUSD");
        when(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection()))
            .thenReturn(intervals("1h"));
        when(marketSymbolRepository.findByExchangeOrderByMarketTypeAscSymbolAsc(Exchange.BINANCE))
            .thenReturn(List.of(symbol));

        MarketCatalogResponse result = service.catalog();

        assertThat(result.symbols()).hasSize(1);
        assertThat(result.symbols().get(0).id()).isEqualTo("binance-coinm-perp-btcusd");
        assertThat(result.symbols().get(0).instrumentType()).isEqualTo("perpetual");
        assertThat(result.symbols().get(0).market()).isEqualTo("futures");
        assertThat(result.symbols().get(0).displayName()).isEqualTo("BTC/USD Perp");
    }

    @Test
    void candlesShouldReturnCandlesInRequestedTimeRange() {
        MarketSymbol symbol = marketSymbol(MarketType.SPOT, "BTCUSDT");
        ReflectionTestUtils.setField(symbol, "id", 10L);
        when(intervalRepository.findByCodeInAndEnabledTrue(Mockito.anyCollection()))
            .thenReturn(intervals("1h"));
        when(marketSymbolRepository.findByExchangeAndMarketTypeAndSymbol(
            Exchange.BINANCE,
            MarketType.SPOT,
            "BTCUSDT"
        )).thenReturn(java.util.Optional.of(symbol));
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

    private List<KlineInterval> intervals(String... codes) {
        return java.util.Arrays.stream(codes)
            .map(code -> new KlineInterval(code, 60, true))
            .toList();
    }

    private MarketSymbol marketSymbol(MarketType marketType, String symbol) {
        return new MarketSymbol(
            Exchange.BINANCE,
            marketType,
            symbol,
            null,
            null,
            MarketSymbolStatus.UNKNOWN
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
