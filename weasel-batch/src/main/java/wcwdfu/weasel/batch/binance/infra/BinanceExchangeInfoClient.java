package wcwdfu.weasel.batch.binance.infra;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolInfo;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatus;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Component
public class BinanceExchangeInfoClient {

    private static final String SPOT_EXCHANGE_INFO_URL = "https://api.binance.com/api/v3/exchangeInfo";
    private static final String USD_M_FUTURES_EXCHANGE_INFO_URL = "https://fapi.binance.com/fapi/v1/exchangeInfo";

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public BinanceExchangeInfoClient(ObjectMapper objectMapper) {
        this.httpClient = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
        this.objectMapper = objectMapper;
    }

    public List<BinanceSymbolInfo> listTradingSymbols(MarketType marketType, Collection<String> quoteAssets) {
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
            String status = symbolNode.path("status").asText("");
            String symbol = symbolNode.path("symbol").asText("");
            String baseAsset = symbolNode.path("baseAsset").asText(null);
            String quoteAsset = symbolNode.path("quoteAsset").asText(null);
            if (!"TRADING".equals(status)) {
                continue;
            }
            if (marketType == MarketType.USD_M_FUTURES && !isPerpetualContract(symbolNode)) {
                continue;
            }
            if (symbol.isBlank() || quoteAsset == null || quoteAsset.isBlank()) {
                continue;
            }
            if (!normalizedQuoteAssets.isEmpty() && !normalizedQuoteAssets.contains(quoteAsset.toUpperCase())) {
                continue;
            }
            results.add(new BinanceSymbolInfo(
                marketType,
                symbol.toUpperCase(),
                baseAsset == null ? null : baseAsset.toUpperCase(),
                quoteAsset.toUpperCase(),
                MarketSymbolStatus.TRADING
            ));
        }
        return results;
    }

    private boolean isPerpetualContract(JsonNode symbolNode) {
        return "PERPETUAL".equals(symbolNode.path("contractType").asText(""));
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
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .GET()
                .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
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
                results.add(quoteAsset.trim().toUpperCase());
            }
        }
        return results;
    }
}
