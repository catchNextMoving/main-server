package wcwdfu.weasel.batch.binance.infra.exchange;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import wcwdfu.weasel.batch.binance.catalog.BinanceSymbolInfo;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Component
public class BinanceExchangeInfoClient {

    private static final String SPOT_EXCHANGE_INFO_URL = "https://api.binance.com/api/v3/exchangeInfo";
    private static final String USD_M_FUTURES_EXCHANGE_INFO_URL = "https://fapi.binance.com/fapi/v1/exchangeInfo";

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final BinanceRequestWeightLimiter limiter;

    public BinanceExchangeInfoClient(ObjectMapper objectMapper, BinanceRequestWeightLimiter limiter) {
        this.httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
        this.objectMapper = objectMapper;
        this.limiter = limiter;
    }

    public List<BinanceSymbolInfo> listTradingSymbols(MarketType marketType, Collection<String> quoteAssets) {
        return listSymbols(marketType, quoteAssets).stream()
            .filter(symbol -> symbol.status() == MarketSymbolStatus.TRADING)
            .toList();
    }

    public List<BinanceSymbolInfo> listSymbols(MarketType marketType, Collection<String> quoteAssets) {
        if (marketType == MarketType.COIN_M_FUTURES) {
            throw new IllegalArgumentException("symbols=ALL is not supported for COIN_M_FUTURES yet.");
        }

        Set<String> normalizedQuoteAssets = normalizeQuoteAssets(quoteAssets);
        JsonNode root = fetchExchangeInfo(marketType);
        JsonNode symbols = root.path("symbols");
        if (!symbols.isArray()) {
            throw new IllegalStateException("Unexpected Binance exchangeInfo response. marketType=" + marketType);
        }

        List<BinanceSymbolInfo> results = new ArrayList<>();
        for (JsonNode symbolNode : symbols) {
            String providerStatus = symbolNode.path("status").asString("").trim().toUpperCase(Locale.ROOT);
            String symbol = symbolNode.path("symbol").asString("");
            String baseAsset = symbolNode.path("baseAsset").asString(null);
            String quoteAsset = symbolNode.path("quoteAsset").asString(null);
            if (marketType == MarketType.USD_M_FUTURES && !isPerpetualContract(symbolNode)) {
                continue;
            }
            if (symbol.isBlank() || quoteAsset == null || quoteAsset.isBlank()) {
                continue;
            }
            if (!normalizedQuoteAssets.isEmpty()
                && !normalizedQuoteAssets.contains(quoteAsset.toUpperCase(Locale.ROOT))) {
                continue;
            }
            results.add(new BinanceSymbolInfo(
                marketType,
                symbol.toUpperCase(Locale.ROOT),
                baseAsset == null ? null : baseAsset.toUpperCase(Locale.ROOT),
                quoteAsset.toUpperCase(Locale.ROOT),
                mapStatus(providerStatus),
                providerStatus,
                readEpochMillis(symbolNode, "onboardDate"),
                isDelistedStatus(providerStatus) ? readEpochMillis(symbolNode, "deliveryDate") : null
            ));
        }
        return results;
    }

    MarketSymbolStatus mapStatus(String providerStatus) {
        return switch (providerStatus) {
            case "TRADING" -> MarketSymbolStatus.TRADING;
            case "BREAK" -> MarketSymbolStatus.BREAK;
            case "HALT", "SETTLING", "PRE_SETTLE" -> MarketSymbolStatus.HALT;
            case "CLOSE", "CLOSED", "EXPIRED", "DELISTED" -> MarketSymbolStatus.DELISTED;
            default -> MarketSymbolStatus.UNKNOWN;
        };
    }

    private boolean isDelistedStatus(String providerStatus) {
        return mapStatus(providerStatus) == MarketSymbolStatus.DELISTED;
    }

    private Instant readEpochMillis(JsonNode node, String fieldName) {
        JsonNode value = node.path(fieldName);
        if (!value.canConvertToLong()) {
            return null;
        }
        long epochMillis = value.asLong();
        return epochMillis > 0 ? Instant.ofEpochMilli(epochMillis) : null;
    }

    private boolean isPerpetualContract(JsonNode symbolNode) {
        return "PERPETUAL".equals(symbolNode.path("contractType").asString(""));
    }

    private JsonNode fetchExchangeInfo(MarketType marketType) {
        String url = switch (marketType) {
            case SPOT -> SPOT_EXCHANGE_INFO_URL;
            case USD_M_FUTURES -> USD_M_FUTURES_EXCHANGE_INFO_URL;
            case COIN_M_FUTURES -> throw new IllegalArgumentException(
                "exchangeInfo is not supported for COIN_M_FUTURES yet."
            );
        };

        try {
            var permit = limiter.reserve(URI.create(url).getPath());
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            limiter.observe(permit, response.statusCode(),
                response.headers().firstValue(permit.rule().header()).orElse(null),
                response.headers().firstValue("Retry-After").orElse(null));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Failed to fetch Binance exchangeInfo. status="
                    + response.statusCode() + ", url=" + url);
            }
            return objectMapper.readTree(response.body());
        } catch (IOException e) {
            throw new IllegalStateException("Failed to fetch Binance exchangeInfo. url=" + url, e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while fetching Binance exchangeInfo. url=" + url, e);
        }
    }

    private Set<String> normalizeQuoteAssets(Collection<String> quoteAssets) {
        Set<String> results = new HashSet<>();
        for (String quoteAsset : quoteAssets) {
            if (quoteAsset != null && !quoteAsset.isBlank()) {
                results.add(quoteAsset.trim().toUpperCase(Locale.ROOT));
            }
        }
        return results;
    }
}
