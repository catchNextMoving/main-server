package wcwdfu.weasel.batch.binance.audit;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.LinkedHashSet;
import java.util.Set;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import wcwdfu.weasel.batch.binance.infra.BinancePublicDataUrlBuilder;
import wcwdfu.weasel.market.symbol.domain.MarketType;

@Component
public class BinanceHistoricalArchiveClient {

    private static final int MAX_ATTEMPTS = 3;

    private final BinancePublicDataUrlBuilder urlBuilder;
    private final HttpClient httpClient;

    @Autowired
    public BinanceHistoricalArchiveClient(BinancePublicDataUrlBuilder urlBuilder) {
        this(
            urlBuilder,
            HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build()
        );
    }

    BinanceHistoricalArchiveClient(BinancePublicDataUrlBuilder urlBuilder, HttpClient httpClient) {
        this.urlBuilder = urlBuilder;
        this.httpClient = httpClient;
    }

    public Set<String> listMonthlyKlineSymbols(MarketType marketType) {
        Set<String> symbols = new LinkedHashSet<>();
        String marker = null;
        do {
            ArchiveSymbolPage page = fetchSymbolPage(marketType, marker);
            symbols.addAll(page.symbols());
            marker = page.nextMarker();
        } while (marker != null);
        return Set.copyOf(symbols);
    }

    public boolean dailyKlineZipExists(MarketType marketType, String symbol, LocalDate targetDay) {
        String url = urlBuilder.buildDailyKlineZipUrl(marketType, symbol, "1d", targetDay);
        return klineZipExists(url);
    }

    public boolean monthlyKlineZipExists(
        MarketType marketType,
        String symbol,
        String interval,
        YearMonth targetMonth
    ) {
        String url = urlBuilder.buildMonthlyKlineZipUrl(marketType, symbol, interval, targetMonth);
        return klineZipExists(url);
    }

    private boolean klineZipExists(String url) {
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(20))
                    .method("HEAD", HttpRequest.BodyPublishers.noBody())
                    .build();
                HttpResponse<Void> response = httpClient.send(request, HttpResponse.BodyHandlers.discarding());
                if (response.statusCode() >= 200 && response.statusCode() < 300) return true;
                if (response.statusCode() == 404) return false;
                if (!isRetryable(response.statusCode())) {
                    throw new IllegalStateException(
                        "Failed to check Binance historical ZIP. status=" + response.statusCode()
                    );
                }
                lastFailure = new IllegalStateException(
                    "Retryable Binance historical ZIP response. status=" + response.statusCode()
                );
            } catch (IOException e) {
                lastFailure = new IllegalStateException("Failed to check Binance historical ZIP.", e);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while checking Binance historical ZIP.", e);
            }
        }
        throw lastFailure == null ? new IllegalStateException("Failed to check Binance historical ZIP.") : lastFailure;
    }

    private ArchiveSymbolPage fetchSymbolPage(MarketType marketType, String marker) {
        String url = urlBuilder.buildMonthlyKlineSymbolListingUrl(marketType, marker);
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .GET()
                .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException(
                    "Failed to list Binance historical symbols. status=" + response.statusCode()
                );
            }
            return parseSymbolPage(response.body(), urlBuilder.monthlyKlineSymbolPrefix(marketType));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to list Binance historical symbols.", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while listing Binance historical symbols.", e);
        }
    }

    ArchiveSymbolPage parseSymbolPage(String body, String expectedPrefix) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            Document document = factory.newDocumentBuilder().parse(new InputSource(new StringReader(body)));

            Set<String> symbols = new LinkedHashSet<>();
            NodeList prefixes = document.getElementsByTagName("CommonPrefixes");
            for (int index = 0; index < prefixes.getLength(); index++) {
                NodeList children = prefixes.item(index).getChildNodes();
                for (int childIndex = 0; childIndex < children.getLength(); childIndex++) {
                    if (!"Prefix".equals(children.item(childIndex).getNodeName())) continue;
                    String symbol = extractSymbol(children.item(childIndex).getTextContent(), expectedPrefix);
                    if (symbol != null) symbols.add(symbol);
                }
            }

            boolean truncated = Boolean.parseBoolean(textContent(document, "IsTruncated"));
            String nextMarker = truncated ? textContent(document, "NextMarker") : null;
            if (truncated && (nextMarker == null || nextMarker.isBlank())) {
                throw new IllegalStateException("Truncated Binance symbol listing did not contain NextMarker.");
            }
            return new ArchiveSymbolPage(Set.copyOf(symbols), blankToNull(nextMarker));
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to parse Binance historical symbol listing.", e);
        }
    }

    private String extractSymbol(String value, String expectedPrefix) {
        if (value == null || !value.startsWith(expectedPrefix) || !value.endsWith("/")) return null;
        String symbol = value.substring(expectedPrefix.length(), value.length() - 1);
        return symbol.isBlank() || symbol.contains("/") ? null : symbol;
    }

    private String textContent(Document document, String tagName) {
        NodeList nodes = document.getElementsByTagName(tagName);
        return nodes.getLength() == 0 ? null : nodes.item(0).getTextContent();
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value;
    }

    private boolean isRetryable(int statusCode) {
        return statusCode == 429 || statusCode >= 500;
    }

    record ArchiveSymbolPage(Set<String> symbols, String nextMarker) {
    }
}
