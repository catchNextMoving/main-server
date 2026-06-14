package wcwdfu.weasel.market.service;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.market.api.response.MarketCandleDataResponse;
import wcwdfu.weasel.market.api.response.MarketCandleResponse;
import wcwdfu.weasel.market.api.response.MarketCatalogAssetClassResponse;
import wcwdfu.weasel.market.api.response.MarketCatalogExchangeResponse;
import wcwdfu.weasel.market.api.response.MarketCatalogInstrumentTypeResponse;
import wcwdfu.weasel.market.api.response.MarketCatalogResponse;
import wcwdfu.weasel.market.api.response.MarketListingResponse;
import wcwdfu.weasel.market.candle.domain.KlineCandle;
import wcwdfu.weasel.market.candle.domain.KlineInterval;
import wcwdfu.weasel.market.candle.infra.KlineCandleRepository;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;

@Service
@Transactional(readOnly = true)
public class MarketDataQueryService {

    private static final String ASSET_CLASS_CRYPTO = "crypto";
    private static final String DATA_PROVIDER_BINANCE = "binance";
    private static final int MAX_CANDLE_COUNT = 5_000;
    private static final List<String> TIMEFRAME_ORDER = List.of(
        "5m",
        "15m",
        "30m",
        "1h",
        "2h",
        "4h",
        "6h",
        "8h",
        "12h",
        "1d",
        "3d",
        "1w"
    );
    private final MarketSymbolRepository marketSymbolRepository;
    private final KlineIntervalRepository intervalRepository;
    private final KlineCandleRepository candleRepository;

    public MarketDataQueryService(
        MarketSymbolRepository marketSymbolRepository,
        KlineIntervalRepository intervalRepository,
        KlineCandleRepository candleRepository
    ) {
        this.marketSymbolRepository = marketSymbolRepository;
        this.intervalRepository = intervalRepository;
        this.candleRepository = candleRepository;
    }

    public MarketCatalogResponse catalog() {
        List<String> supportedTimeframes = supportedTimeframes();
        List<MarketListingResponse> listings = marketSymbolRepository
            .findByExchangeOrderByMarketTypeAscSymbolAsc(Exchange.BINANCE)
            .stream()
            .map(symbol -> toListing(symbol, supportedTimeframes))
            .toList();

        return new MarketCatalogResponse(
            List.of(new MarketCatalogAssetClassResponse(ASSET_CLASS_CRYPTO, "Crypto")),
            List.of(new MarketCatalogExchangeResponse(Exchange.BINANCE.name(), "Binance", List.of(ASSET_CLASS_CRYPTO))),
            List.of(
                new MarketCatalogInstrumentTypeResponse(
                    "spot",
                    "Spot",
                    ASSET_CLASS_CRYPTO,
                    Exchange.BINANCE.name(),
                    "spot"
                ),
                new MarketCatalogInstrumentTypeResponse(
                    "perpetual",
                    "Perpetual Futures",
                    ASSET_CLASS_CRYPTO,
                    Exchange.BINANCE.name(),
                    "futures"
                )
            ),
            listings
        );
    }

    public MarketCandleResponse candles(String listingId, String timeframe, Long startTime, Long endTime) {
        String normalizedListingId = requireText(listingId, "listingId");
        String normalizedTimeframe = requireText(timeframe, "timeframe");
        TimeRange timeRange = requireTimeRange(startTime, endTime);
        Map<String, KlineInterval> supportedIntervals = supportedIntervalsByCode();

        KlineInterval interval = supportedIntervals.get(normalizedTimeframe);
        if (interval == null) {
            throw new MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_TIMEFRAME_NOT_SUPPORTED",
                "Unsupported market timeframe.",
                Map.of("timeframe", normalizedTimeframe)
            );
        }
        assertCandleRangeWithinLimit(timeRange, interval);

        MarketListings.ListingKey listingKey = parseListingId(normalizedListingId);
        MarketSymbol marketSymbol = marketSymbolRepository
            .findByExchangeAndMarketTypeAndSymbol(
                listingKey.exchange(),
                listingKey.marketType(),
                listingKey.symbol()
            )
            .orElseThrow(() -> new MarketApiException(
                HttpStatus.NOT_FOUND,
                "MARKET_SYMBOL_NOT_FOUND",
                "Market listing was not found.",
                Map.of("listingId", normalizedListingId)
            ));

        List<KlineCandle> candles = candleRepository
            .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeBetweenOrderByIdOpenTimeAsc(
                marketSymbol.getId(),
                normalizedTimeframe,
                timeRange.start(),
                timeRange.end()
            );

        return new MarketCandleResponse(
            MarketListings.listingId(marketSymbol),
            ASSET_CLASS_CRYPTO,
            marketSymbol.getExchange().name(),
            MarketListings.instrumentType(marketSymbol.getMarketType()),
            MarketListings.market(marketSymbol.getMarketType()),
            marketSymbol.getSymbol(),
            DATA_PROVIDER_BINANCE,
            normalizedTimeframe,
            candles.stream()
                .map(this::toCandle)
                .toList()
        );
    }

    private List<String> supportedTimeframes() {
        Set<String> enabledCodes = new HashSet<>(supportedIntervalsByCode()
            .keySet());
        return TIMEFRAME_ORDER.stream()
            .filter(enabledCodes::contains)
            .toList();
    }

    private Map<String, KlineInterval> supportedIntervalsByCode() {
        return intervalRepository.findByCodeInAndEnabledTrue(TIMEFRAME_ORDER)
            .stream()
            .collect(Collectors.toMap(KlineInterval::getCode, Function.identity()));
    }

    private void assertCandleRangeWithinLimit(TimeRange timeRange, KlineInterval interval) {
        long durationSeconds = interval.getDurationMinutes() * 60L;
        if (durationSeconds <= 0L) {
            throw new MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_TIMEFRAME_NOT_SUPPORTED",
                "Unsupported market timeframe.",
                Map.of("timeframe", interval.getCode())
            );
        }
        long rangeSeconds = timeRange.end().getEpochSecond() - timeRange.start().getEpochSecond();
        long estimatedCount = (rangeSeconds / durationSeconds) + 1L;
        if (estimatedCount > MAX_CANDLE_COUNT) {
            throw new MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_CANDLE_RANGE_TOO_LARGE",
                "Market candle range is too large.",
                Map.of(
                    "maxCandles", MAX_CANDLE_COUNT,
                    "estimatedCandles", estimatedCount,
                    "timeframe", interval.getCode()
                )
            );
        }
    }

    private MarketListingResponse toListing(MarketSymbol symbol, List<String> supportedTimeframes) {
        MarketListings.SymbolParts symbolParts = MarketListings.symbolParts(symbol);
        return new MarketListingResponse(
            MarketListings.listingId(symbol),
            ASSET_CLASS_CRYPTO,
            symbol.getExchange().name(),
            MarketListings.instrumentType(symbol.getMarketType()),
            MarketListings.market(symbol.getMarketType()),
            symbol.getSymbol(),
            MarketListings.displayName(symbol),
            symbolParts.baseSymbol(),
            symbolParts.quoteSymbol(),
            DATA_PROVIDER_BINANCE,
            supportedTimeframes
        );
    }

    private MarketCandleDataResponse toCandle(KlineCandle candle) {
        return new MarketCandleDataResponse(
            candle.getId().getOpenTime().getEpochSecond(),
            candle.getOpenPrice(),
            candle.getHighPrice(),
            candle.getLowPrice(),
            candle.getClosePrice(),
            candle.getVolume()
        );
    }

    private String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_INVALID_REQUEST",
                "Required market request parameter is missing.",
                Map.of("parameter", name)
            );
        }
        return value.trim();
    }

    private TimeRange requireTimeRange(Long startTime, Long endTime) {
        if (startTime == null || endTime == null) {
            throw new MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_INVALID_REQUEST",
                "startTime and endTime are required.",
                Map.of(
                    "startTime", startTime == null ? "null" : startTime,
                    "endTime", endTime == null ? "null" : endTime
                )
            );
        }

        if (startTime > endTime) {
            throw new MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_INVALID_REQUEST",
                "startTime must be less than or equal to endTime.",
                Map.of("startTime", startTime, "endTime", endTime)
            );
        }

        return new TimeRange(Instant.ofEpochSecond(startTime), Instant.ofEpochSecond(endTime));
    }

    private MarketListings.ListingKey parseListingId(String listingId) {
        return MarketListings.parseListingId(listingId)
            .orElseThrow(() -> new MarketApiException(
                HttpStatus.NOT_FOUND,
                "MARKET_SYMBOL_NOT_FOUND",
                "Market listing was not found.",
                Map.of("listingId", listingId)
            ));
    }

    private record TimeRange(
        Instant start,
        Instant end
    ) {
    }
}
