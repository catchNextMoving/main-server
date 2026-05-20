package wcwdfu.weasel.market.service;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.time.Instant;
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
import wcwdfu.weasel.market.symbol.domain.MarketType;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;

@Service
@Transactional(readOnly = true)
public class MarketDataQueryService {

    private static final String ASSET_CLASS_CRYPTO = "crypto";
    private static final String DATA_PROVIDER_BINANCE = "binance";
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
    private static final List<String> QUOTE_SUFFIXES = List.of("USDT", "USDC", "BUSD", "BTC", "ETH", "BNB", "USD");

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

        if (!supportedTimeframes().contains(normalizedTimeframe)) {
            throw new MarketApiException(
                HttpStatus.BAD_REQUEST,
                "MARKET_TIMEFRAME_NOT_SUPPORTED",
                "Unsupported market timeframe.",
                Map.of("timeframe", normalizedTimeframe)
            );
        }

        ListingKey listingKey = parseListingId(normalizedListingId);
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
            listingId(marketSymbol),
            ASSET_CLASS_CRYPTO,
            marketSymbol.getExchange().name(),
            instrumentType(marketSymbol.getMarketType()),
            market(marketSymbol.getMarketType()),
            marketSymbol.getSymbol(),
            DATA_PROVIDER_BINANCE,
            normalizedTimeframe,
            candles.stream()
                .map(this::toCandle)
                .toList()
        );
    }

    private List<String> supportedTimeframes() {
        Set<String> enabledCodes = new HashSet<>(intervalRepository.findByCodeInAndEnabledTrue(TIMEFRAME_ORDER)
            .stream()
            .map(KlineInterval::getCode)
            .toList());
        return TIMEFRAME_ORDER.stream()
            .filter(enabledCodes::contains)
            .toList();
    }

    private MarketListingResponse toListing(MarketSymbol symbol, List<String> supportedTimeframes) {
        SymbolParts symbolParts = symbolParts(symbol);
        return new MarketListingResponse(
            listingId(symbol),
            ASSET_CLASS_CRYPTO,
            symbol.getExchange().name(),
            instrumentType(symbol.getMarketType()),
            market(symbol.getMarketType()),
            symbol.getSymbol(),
            displayName(symbol, symbolParts),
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

    private ListingKey parseListingId(String listingId) {
        String normalized = listingId.toLowerCase(Locale.ROOT);

        if (normalized.startsWith("binance-spot-")) {
            return new ListingKey(Exchange.BINANCE, MarketType.SPOT, symbolToken(normalized, "binance-spot-"));
        }

        if (normalized.startsWith("binance-perp-")) {
            return new ListingKey(Exchange.BINANCE, MarketType.USD_M_FUTURES, symbolToken(normalized, "binance-perp-"));
        }

        if (normalized.startsWith("binance-coinm-perp-")) {
            return new ListingKey(
                Exchange.BINANCE,
                MarketType.COIN_M_FUTURES,
                symbolToken(normalized, "binance-coinm-perp-")
            );
        }

        throw new MarketApiException(
            HttpStatus.NOT_FOUND,
            "MARKET_SYMBOL_NOT_FOUND",
            "Market listing was not found.",
            Map.of("listingId", listingId)
        );
    }

    private String symbolToken(String listingId, String prefix) {
        String symbol = listingId.substring(prefix.length()).trim().toUpperCase(Locale.ROOT);
        if (symbol.isBlank()) {
            throw new MarketApiException(
                HttpStatus.NOT_FOUND,
                "MARKET_SYMBOL_NOT_FOUND",
                "Market listing was not found.",
                Map.of("listingId", listingId)
            );
        }
        return symbol;
    }

    private String listingId(MarketSymbol symbol) {
        String symbolToken = symbol.getSymbol().toLowerCase(Locale.ROOT);
        return switch (symbol.getMarketType()) {
            case SPOT -> "binance-spot-" + symbolToken;
            case USD_M_FUTURES -> "binance-perp-" + symbolToken;
            case COIN_M_FUTURES -> "binance-coinm-perp-" + symbolToken;
        };
    }

    private String instrumentType(MarketType marketType) {
        return switch (marketType) {
            case SPOT -> "spot";
            case USD_M_FUTURES, COIN_M_FUTURES -> "perpetual";
        };
    }

    private String market(MarketType marketType) {
        return switch (marketType) {
            case SPOT -> "spot";
            case USD_M_FUTURES, COIN_M_FUTURES -> "futures";
        };
    }

    private String displayName(MarketSymbol symbol, SymbolParts symbolParts) {
        String baseDisplay = symbolParts.quoteSymbol() == null
            ? symbol.getSymbol()
            : symbolParts.baseSymbol() + "/" + symbolParts.quoteSymbol();
        if (symbol.getMarketType() == MarketType.SPOT) {
            return baseDisplay;
        }
        return baseDisplay + " Perp";
    }

    private SymbolParts symbolParts(MarketSymbol symbol) {
        if (symbol.getBaseAsset() != null && symbol.getQuoteAsset() != null) {
            return new SymbolParts(symbol.getBaseAsset(), symbol.getQuoteAsset());
        }

        String token = symbol.getSymbol();
        for (String suffix : QUOTE_SUFFIXES) {
            if (token.endsWith(suffix) && token.length() > suffix.length()) {
                return new SymbolParts(token.substring(0, token.length() - suffix.length()), suffix);
            }
        }
        return new SymbolParts(token, null);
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

    private record ListingKey(
        Exchange exchange,
        MarketType marketType,
        String symbol
    ) {
    }

    private record SymbolParts(
        String baseSymbol,
        String quoteSymbol
    ) {
    }

    private record TimeRange(
        Instant start,
        Instant end
    ) {
    }
}
