package wcwdfu.weasel.tradingjournal.infra.binance;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedLedgerEvent;

@Component
public class BinanceUsdmUserDataClient {

    private final RestClient restClient;
    private final Clock clock;
    private final String baseUrl;

    @Autowired
    public BinanceUsdmUserDataClient(
        @Value("${app.trading-journal.binance-base-url:https://fapi.binance.com}") String baseUrl,
        @Value("${app.trading-journal.request-timeout:20s}") Duration requestTimeout
    ) {
        this(baseUrl, requestTimeout, Clock.systemUTC());
    }

    BinanceUsdmUserDataClient(String baseUrl, Duration requestTimeout, Clock clock) {
        this.baseUrl = baseUrl;
        this.clock = clock;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(requestTimeout);
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    public void validateCredentials(Credentials credentials) {
        signedGet("/fapi/v3/account", Map.of("recvWindow", "5000"), credentials);
    }

    public String requestArchive(String kind, long fromEpochMs, long toEpochMs, Credentials credentials) {
        JsonNode response = signedGet(archivePath(kind), Map.of(
            "startTime", Long.toString(fromEpochMs),
            "endTime", Long.toString(toEpochMs),
            "recvWindow", "5000"
        ), credentials);
        String id = text(response, "downloadId", "id");
        if (id == null || id.isBlank()) throw new BinanceJournalClientException("BINANCE_ARCHIVE_ID_MISSING");
        return id;
    }

    public ArchiveStatus archiveStatus(String kind, String id, Credentials credentials) {
        JsonNode response = signedGet(archivePath(kind) + "/id", Map.of(
            "downloadId", id,
            "recvWindow", "5000"
        ), credentials);
        String status = text(response, "status");
        String url = text(response, "url", "downloadLink", "link");
        return new ArchiveStatus(status == null ? "processing" : status, url);
    }

    public byte[] downloadArchive(String url) {
        URI uri = URI.create(url);
        URI base = URI.create(baseUrl);
        boolean sameHost = uri.getHost() != null && uri.getHost().equalsIgnoreCase(base.getHost());
        boolean binanceHost = uri.getHost() != null && (
            "binance.com".equalsIgnoreCase(uri.getHost())
                || uri.getHost().toLowerCase(java.util.Locale.ROOT).endsWith(".binance.com")
        );
        boolean trusted = ("https".equalsIgnoreCase(uri.getScheme()) && (sameHost || binanceHost))
            || ("http".equalsIgnoreCase(uri.getScheme()) && sameHost);
        if (!trusted) throw new BinanceJournalClientException("BINANCE_ARCHIVE_URL_REJECTED");
        return restClient.get().uri(uri).retrieve().body(byte[].class);
    }

    public List<ImportedFill> parseTradeArchive(byte[] archive) {
        return csvRows(archive).stream().map(row -> new ImportedFill(
            number(row, "id", "tradeId").longValueExact(),
            number(row, "orderId").longValueExact(),
            required(row, "symbol"),
            required(row, "side"),
            value(row, "positionSide", "BOTH"),
            number(row, "price"),
            number(row, "qty", "quantity"),
            number(row, "quoteQty", "quoteQuantity"),
            number(row, "commission"),
            required(row, "commissionAsset"),
            number(row, "realizedPnl"),
            number(row, "time", "executedAtEpochMs").longValueExact(),
            Boolean.parseBoolean(value(row, "maker", value(row, "isMaker", "false")))
        )).toList();
    }

    public List<ImportedLedgerEvent> parseIncomeArchive(byte[] archive) {
        return csvRows(archive).stream().map(row -> new ImportedLedgerEvent(
            number(row, "tranId", "transactionId").longValueExact(),
            required(row, "incomeType"),
            required(row, "asset"),
            value(row, "symbol", ""),
            number(row, "income", "amount"),
            number(row, "time", "occurredAtEpochMs").longValueExact()
        )).toList();
    }

    private JsonNode signedGet(String path, Map<String, String> parameters, Credentials credentials) {
        Map<String, String> signed = new java.util.TreeMap<>(parameters);
        signed.put("timestamp", Long.toString(clock.millis()));
        String query = query(signed);
        String signature = hmac(query, credentials.apiSecret());
        return restClient.get()
            .uri(path + "?" + query + "&signature=" + signature)
            .header("X-MBX-APIKEY", credentials.apiKey())
            .header(HttpHeaders.ACCEPT, "application/json")
            .retrieve()
            .body(JsonNode.class);
    }

    private String archivePath(String kind) {
        return "TRADE".equals(kind) ? "/fapi/v1/trade/asyn" : "/fapi/v1/income/asyn";
    }

    private String query(Map<String, String> values) {
        return values.entrySet().stream()
            .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
            .collect(java.util.stream.Collectors.joining("&"));
    }

    private String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private String hmac(String query, String secret) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(query.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException exception) {
            throw new BinanceJournalClientException("BINANCE_SIGNATURE_FAILED", exception);
        }
    }

    private List<Map<String, String>> csvRows(byte[] archive) {
        try {
            byte[] csv = unzipIfNeeded(archive);
            String content = new String(csv, StandardCharsets.UTF_8).replace("\r\n", "\n");
            String[] lines = content.split("\n");
            if (lines.length < 2) return List.of();
            List<String> headers = splitCsv(lines[0]);
            List<Map<String, String>> rows = new ArrayList<>();
            for (int index = 1; index < lines.length; index++) {
                if (lines[index].isBlank()) continue;
                List<String> values = splitCsv(lines[index]);
                Map<String, String> row = new LinkedHashMap<>();
                for (int column = 0; column < headers.size(); column++) {
                    row.put(headers.get(column), column < values.size() ? values.get(column) : "");
                }
                rows.add(row);
            }
            return rows;
        } catch (IOException exception) {
            throw new BinanceJournalClientException("BINANCE_ARCHIVE_INVALID", exception);
        }
    }

    private byte[] unzipIfNeeded(byte[] bytes) throws IOException {
        if (bytes.length < 2 || bytes[0] != 'P' || bytes[1] != 'K') return bytes;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes));
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            ZipEntry entry = zip.getNextEntry();
            if (entry == null || entry.isDirectory()) throw new IOException("Archive contains no CSV entry.");
            zip.transferTo(output);
            return output.toByteArray();
        }
    }

    private List<String> splitCsv(String line) {
        List<String> values = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean quoted = false;
        for (int index = 0; index < line.length(); index++) {
            char character = line.charAt(index);
            if (character == '"') {
                if (quoted && index + 1 < line.length() && line.charAt(index + 1) == '"') {
                    current.append('"');
                    index++;
                } else quoted = !quoted;
            } else if (character == ',' && !quoted) {
                values.add(current.toString());
                current.setLength(0);
            } else current.append(character);
        }
        values.add(current.toString());
        return values;
    }

    private BigDecimal number(Map<String, String> row, String... names) {
        return new BigDecimal(required(row, names));
    }

    private String required(Map<String, String> row, String... names) {
        for (String name : names) {
            String value = row.get(name);
            if (value != null && !value.isBlank()) return value;
        }
        throw new BinanceJournalClientException("BINANCE_ARCHIVE_FIELD_MISSING");
    }

    private String value(Map<String, String> row, String name, String fallback) {
        String value = row.get(name);
        return value == null || value.isBlank() ? fallback : value;
    }

    private String text(JsonNode node, String... fields) {
        for (String field : fields) {
            JsonNode value = node == null ? null : node.get(field);
            if (value != null && !value.isNull()) return value.asText();
        }
        return null;
    }

    public record Credentials(String apiKey, String apiSecret) {
    }

    public record ArchiveStatus(String status, String url) {
        public boolean ready() {
            return url != null && !url.isBlank()
                && ("completed".equalsIgnoreCase(status) || "ready".equalsIgnoreCase(status));
        }
    }
}
