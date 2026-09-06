package wcwdfu.weasel.market.service;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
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
import wcwdfu.weasel.market.candle.domain.CalendarCandlePeriod;
import wcwdfu.weasel.market.candle.domain.KlineInterval;
import wcwdfu.weasel.market.candle.infra.KlineCandleRepository;
import wcwdfu.weasel.market.candle.infra.KlineIntervalRepository;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;

@Service
@Transactional(readOnly = true)
public class MarketDataQueryService {

    private static final int MAX_CANDLE_COUNT = 5_000;
    private static final int MIN_LATEST_CANDLE_LIMIT = 1;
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
        "1w",
        "1M",
        "1y"
    );
    private final MarketSymbolRepository marketSymbolRepository;
    private final KlineIntervalRepository intervalRepository;
    private final KlineCandleRepository candleRepository;
    private final MarketCatalogDefaultPolicy defaultPolicy;

    public MarketDataQueryService(
        MarketSymbolRepository marketSymbolRepository,
        KlineIntervalRepository intervalRepository,
        KlineCandleRepository candleRepository,
        MarketCatalogDefaultPolicy defaultPolicy
    ) {
        this.marketSymbolRepository = marketSymbolRepository;
        this.intervalRepository = intervalRepository;
        this.candleRepository = candleRepository;
        this.defaultPolicy = defaultPolicy;
    }

    public MarketCatalogResponse catalog() {
        List<String> supportedTimeframes = supportedTimeframes();
        List<MarketSymbol> symbols = marketSymbolRepository
            .findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc();
        List<MarketListingResponse> listings = symbols.stream()
            .map(symbol -> toListing(symbol, supportedTimeframes))
            .toList();

        return new MarketCatalogResponse(
            defaultPolicy.resolveListingId(symbols),
            symbols.stream()
                .map(MarketSymbol::getAssetClass)
                .distinct()
                .map(assetClass -> new MarketCatalogAssetClassResponse(assetClass, assetClass))
                .toList(),
            exchanges(symbols),
            instrumentTypes(symbols),
            listings
        );
    }

    public MarketCandleResponse candles(String listingId, String timeframe, Long startTime, Long endTime) {
        String normalizedListingId = requireText(listingId, "listingId");
        String normalizedTimeframe = requireText(timeframe, "timeframe");
        TimeRange timeRange = requireTimeRange(startTime, endTime);
        KlineInterval interval = requireSupportedInterval(normalizedTimeframe);
        assertCandleRangeWithinLimit(timeRange, interval);

        MarketSymbol marketSymbol = requireMarketSymbol(normalizedListingId);

        List<KlineCandle> candles = candleRepository
            .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeBetweenOrderByIdOpenTimeAsc(
                marketSymbol.getId(),
                normalizedTimeframe,
                timeRange.start(),
                timeRange.end()
            );

        return toCandleResponse(marketSymbol, normalizedTimeframe, candles);
    }

    public MarketCandleResponse latestCandles(
        String listingId,
        String timeframe,
        Integer limit,
        Long endTime
    ) {
        String normalizedListingId = requireText(listingId, "listingId");
        String normalizedTimeframe = requireText(timeframe, "timeframe");
        int normalizedLimit = requireLatestCandleLimit(limit);
        Instant normalizedEndTime = endTime == null
            ? Instant.now()
            : Instant.ofEpochSecond(endTime);
        requireSupportedInterval(normalizedTimeframe);
        MarketSymbol marketSymbol = requireMarketSymbol(normalizedListingId);

        List<KlineCandle> candles = new ArrayList<>(candleRepository
            .findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
                marketSymbol.getId(),
                normalizedTimeframe,
                normalizedEndTime,
                PageRequest.of(0, normalizedLimit)
            ));
        Collections.reverse(candles);

        List<KlineCandle> distinctCandles = new ArrayList<>(candles.stream()
            .collect(Collectors.toMap(
                candle -> candle.getId().getOpenTime(),
                Function.identity(),
                (first, ignored) -> first,
                LinkedHashMap::new
            ))
            .values());

        return toCandleResponse(
            marketSymbol,
            normalizedTimeframe,
            distinctCandles.subList(
                Math.max(0, distinctCandles.size() - normalizedLimit),
                distinctCandles.size()
            )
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

    private KlineInterval requireSupportedInterval(String timeframe) {
        KlineInterval interval = supportedIntervalsByCode().get(timeframe);
        if (interval == null) {
            throw new MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_TIMEFRAME_NOT_SUPPORTED",
                "Unsupported market timeframe.",
                Map.of("timeframe", timeframe)
            );
        }
        return interval;
    }

    private MarketSymbol requireMarketSymbol(String listingId) {
        return marketSymbolRepository.findByListingId(listingId)
            .orElseThrow(() -> new MarketApiException(
                HttpStatus.NOT_FOUND,
                "MARKET_SYMBOL_NOT_FOUND",
                "Market listing was not found.",
                Map.of("listingId", listingId)
            ));
    }

    private void assertCandleRangeWithinLimit(TimeRange timeRange, KlineInterval interval) {
        long estimatedCount = estimatedCandleCount(timeRange, interval);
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

    private long estimatedCandleCount(TimeRange timeRange, KlineInterval interval) {
        CalendarCandlePeriod period = CalendarCandlePeriod.fromCode(interval.getCode());
        if (period == CalendarCandlePeriod.MONTH || period == CalendarCandlePeriod.YEAR) {
            var start = period.start(timeRange.start().atZone(ZoneOffset.UTC).toLocalDate());
            var end = period.start(timeRange.end().atZone(ZoneOffset.UTC).toLocalDate());
            ChronoUnit unit = period == CalendarCandlePeriod.MONTH ? ChronoUnit.MONTHS : ChronoUnit.YEARS;
            return unit.between(start, end) + 1;
        }
        long durationSeconds = interval.getDurationMinutes() == null ? 0L : interval.getDurationMinutes() * 60L;
        if (durationSeconds <= 0L) {
            throw new MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_TIMEFRAME_NOT_SUPPORTED",
                "Unsupported market timeframe.",
                Map.of("timeframe", interval.getCode())
            );
        }
        long rangeSeconds = timeRange.end().getEpochSecond() - timeRange.start().getEpochSecond();
        return (rangeSeconds / durationSeconds) + 1L;
    }

    private MarketListingResponse toListing(MarketSymbol symbol, List<String> supportedTimeframes) {
        MarketListings.SymbolParts symbolParts = MarketListings.symbolParts(symbol);
        return new MarketListingResponse(
            MarketListings.listingId(symbol),
            symbol.getAssetClass(),
            symbol.getExchangeCode(),
            symbol.getInstrumentType(),
            symbol.getProductForm(),
            symbol.getMarketTypeCode(),
            legacyMarket(symbol),
            symbol.getSymbol(),
            symbol.getStatus().name(),
            symbol.getStatus() == MarketSymbolStatus.TRADING,
            MarketListings.displayName(symbol),
            symbolParts.baseSymbol(),
            symbolParts.quoteSymbol(),
            symbol.getDataProvider(),
            symbol.getCurrency(),
            supportedTimeframes
        );
    }

    private List<MarketCatalogExchangeResponse> exchanges(List<MarketSymbol> symbols) {
        Map<String, Set<String>> assetClassesByExchange = new LinkedHashMap<>();
        symbols.forEach(symbol -> assetClassesByExchange
            .computeIfAbsent(symbol.getExchangeCode(), ignored -> new java.util.LinkedHashSet<>())
            .add(symbol.getAssetClass()));
        return assetClassesByExchange.entrySet().stream()
            .map(entry -> new MarketCatalogExchangeResponse(
                entry.getKey(),
                entry.getKey(),
                List.copyOf(entry.getValue())
            ))
            .toList();
    }

    private String legacyMarket(MarketSymbol symbol) {
        return "BINANCE".equals(symbol.getExchangeCode())
            ? MarketListings.market(symbol.getMarketType())
            : symbol.getProductForm();
    }

    private List<MarketCatalogInstrumentTypeResponse> instrumentTypes(List<MarketSymbol> symbols) {
        return symbols.stream()
            .collect(Collectors.toMap(
                symbol -> symbol.getAssetClass() + "|" + symbol.getExchangeCode() + "|" + symbol.getInstrumentType(),
                symbol -> new MarketCatalogInstrumentTypeResponse(
                    symbol.getInstrumentType(),
                    symbol.getInstrumentType(),
                    symbol.getAssetClass(),
                    symbol.getExchangeCode(),
                    symbol.getProductForm(),
                    legacyMarket(symbol)
                ),
                (left, right) -> left,
                LinkedHashMap::new
            ))
            .values()
            .stream()
            .toList();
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

    private MarketCandleResponse toCandleResponse(
        MarketSymbol marketSymbol,
        String timeframe,
        List<KlineCandle> candles
    ) {
        return new MarketCandleResponse(
            MarketListings.listingId(marketSymbol),
            marketSymbol.getAssetClass(),
            marketSymbol.getExchangeCode(),
            marketSymbol.getInstrumentType(),
            legacyMarket(marketSymbol),
            marketSymbol.getSymbol(),
            marketSymbol.getDataProvider(),
            timeframe,
            candles.stream()
                .map(this::toCandle)
                .toList()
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

    private int requireLatestCandleLimit(Integer limit) {
        if (limit == null || limit < MIN_LATEST_CANDLE_LIMIT || limit > MAX_CANDLE_COUNT) {
            throw new MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_INVALID_REQUEST",
                "limit must be between 1 and 5000.",
                Map.of(
                    "parameter", "limit",
                    "limit", limit == null ? "null" : limit,
                    "min", MIN_LATEST_CANDLE_LIMIT,
                    "max", MAX_CANDLE_COUNT
                )
            );
        }
        return limit;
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

    private record TimeRange(
        Instant start,
        Instant end
    ) {
    }
}
