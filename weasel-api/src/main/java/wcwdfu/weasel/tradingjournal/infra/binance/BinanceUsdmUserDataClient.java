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
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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
import org.springframework.web.client.RestClientResponseException;
import wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter;
import wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter.Permit;
import tools.jackson.databind.JsonNode;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedLedgerEvent;

@Component
public class BinanceUsdmUserDataClient {

    private static final Set<String> BINANCE_ARCHIVE_HOSTS = Set.of(
        "d11ggcthlh2gdm.cloudfront.net"
    );

    private final RestClient restClient;
    private final Clock clock;
    private final String baseUrl;
    private final BinanceRequestWeightLimiter limiter;
    private final BinanceSyncRequestCheckpoint checkpoints;

    @Autowired
    public BinanceUsdmUserDataClient(
        @Value("${app.trading-journal.binance-base-url:https://fapi.binance.com}") String baseUrl,
        @Value("${app.trading-journal.request-timeout:20s}") Duration requestTimeout,
        BinanceRequestWeightLimiter limiter,
        BinanceSyncRequestCheckpoint checkpoints
    ) {
        this(baseUrl, requestTimeout, Clock.systemUTC(), limiter, checkpoints);
    }

    BinanceUsdmUserDataClient(String baseUrl, Duration requestTimeout, Clock clock) {
        this(baseUrl, requestTimeout, clock, null, null);
    }

    BinanceUsdmUserDataClient(String baseUrl, Duration requestTimeout, Clock clock, BinanceRequestWeightLimiter limiter) {
        this(baseUrl, requestTimeout, clock, limiter, null);
    }

    BinanceUsdmUserDataClient(String baseUrl, Duration requestTimeout, Clock clock, BinanceRequestWeightLimiter limiter,
                              BinanceSyncRequestCheckpoint checkpoints) {
        if (limiter != null && requestTimeout.compareTo(limiter.requestLease()) >= 0) {
            throw new IllegalArgumentException("Binance HTTP timeout must be shorter than the request lease.");
        }
        this.baseUrl = baseUrl;
        this.clock = clock;
        this.limiter = limiter;
        this.checkpoints = checkpoints;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(requestTimeout);
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    public void validateCredentials(Credentials credentials) {
        signedGet("/fapi/v3/account", Map.of("recvWindow", "5000"), credentials);
    }

    public String accountAlias(Credentials credentials) {
        JsonNode balances = signedGet("/fapi/v3/balance", Map.of("recvWindow", "5000"), credentials);
        if (balances == null || !balances.isArray() || balances.size() == 0) {
            throw new BinanceJournalClientException("BINANCE_ACCOUNT_ALIAS_MISSING");
        }
        String alias = null;
        for (JsonNode balance : balances) {
            String value = text(balance, "accountAlias");
            if (value == null || value.isBlank() || value.length() > 100) {
                throw new BinanceJournalClientException("BINANCE_ACCOUNT_ALIAS_MISSING");
            }
            if (alias != null && !alias.equals(value)) {
                throw new BinanceJournalClientException("BINANCE_ACCOUNT_ALIAS_INCONSISTENT");
            }
            alias = value;
        }
        return alias;
    }

    public String requestArchive(String kind, long fromEpochMs, long toEpochMs, Credentials credentials) {
        return requestArchive(kind, fromEpochMs, toEpochMs, credentials, () -> { });
    }

    public String requestArchive(String kind, long fromEpochMs, long toEpochMs, Credentials credentials,
                                 Runnable beforeSend) {
        JsonNode response = signedGet(archivePath(kind), Map.of(
            "startTime", Long.toString(fromEpochMs),
            "endTime", Long.toString(toEpochMs),
            "recvWindow", "5000"
        ), credentials, beforeSend);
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
        if (checkpoints != null) checkpoints.beforeRequest();
        URI uri = URI.create(url);
        if (!isTrustedArchiveUri(uri)) throw new BinanceJournalClientException("BINANCE_ARCHIVE_URL_REJECTED");
        return restClient.get().uri(uri).retrieve().body(byte[].class);
    }

    boolean isTrustedArchiveUri(URI uri) {
        URI base = URI.create(baseUrl);
        String host = uri.getHost();
        boolean sameHost = host != null && host.equalsIgnoreCase(base.getHost());
        boolean binanceHost = host != null && (
            "binance.com".equalsIgnoreCase(host)
                || host.toLowerCase(java.util.Locale.ROOT).endsWith(".binance.com")
        );
        boolean archiveHost = host != null && BINANCE_ARCHIVE_HOSTS.contains(
            host.toLowerCase(java.util.Locale.ROOT)
        );
        return ("https".equalsIgnoreCase(uri.getScheme()) && (sameHost || binanceHost || archiveHost))
            || ("http".equalsIgnoreCase(uri.getScheme()) && sameHost);
    }

    public List<ImportedFill> parseTradeArchive(byte[] archive) {
        return csvRows(archive, ArchiveKind.TRADE).stream().map(row -> new ImportedFill(
            number(row, "id", "tradeId", "Trade Id").longValueExact(),
            number(row, "orderId", "Order Id").longValueExact(),
            required(row, "symbol", "Symbol"),
            required(row, "side", "Side").toUpperCase(java.util.Locale.ROOT),
            value(row, List.of("positionSide", "Position Side"), "BOTH")
                .toUpperCase(java.util.Locale.ROOT),
            number(row, "price", "Price"),
            number(row, "qty", "quantity", "Quantity"),
            number(row, "quoteQty", "quoteQuantity", "Amount"),
            monetaryNumber(row, "commission", "Fee"),
            monetaryAsset(row, "commissionAsset", "Fee"),
            number(row, "realizedPnl", "Realized Profit"),
            epochMillis(row, "time", "executedAtEpochMs", "Time(UTC)"),
            Boolean.parseBoolean(value(row, List.of("maker", "isMaker", "Maker"), "false"))
        )).toList();
    }

    public List<ImportedLedgerEvent> parseIncomeArchive(byte[] archive) {
        return csvRows(archive, ArchiveKind.INCOME).stream().map(row -> new ImportedLedgerEvent(
            number(row, "tranId", "transactionId", "Transaction ID").longValueExact(),
            required(row, "incomeType", "type"),
            required(row, "asset", "Asset"),
            value(row, List.of("symbol", "Symbol"), ""),
            number(row, "income", "amount", "Amount"),
            epochMillis(row, "time", "occurredAtEpochMs", "Date(UTC)")
        )).toList();
    }

    // Binance limits time-filtered userTrades and allOrders requests to seven days and 1,000 rows.
    // Split full pages by time rather than accepting a truncated response as a complete history.
    public Set<String> tradedSymbols(InstantRange range, Credentials credentials) {
        Set<String> symbols = new HashSet<>();
        forEachSevenDayRange(range, (from, to) -> collectTradedSymbols(from, to, credentials, symbols));
        return symbols;
    }

    public List<ImportedFill> trades(String symbol, InstantRange range, Credentials credentials) {
        List<ImportedFill> result = new ArrayList<>();
        forEachSevenDayRange(range, (from, to) -> collectTrades(symbol, from, to, credentials, result));
        return result;
    }

    public List<ImportedLedgerEvent> income(InstantRange range, Credentials credentials) {
        List<ImportedLedgerEvent> result = new ArrayList<>();
        forEachSevenDayRange(range, (from, to) -> {
            for (int page = 1; ; page++) {
                JsonNode rows = signedGet("/fapi/v1/income", Map.of(
                    "startTime", Long.toString(from), "endTime", Long.toString(to),
                    "page", Integer.toString(page), "limit", "1000", "recvWindow", "5000"
                ), credentials);
                requireArray(rows);
                for (JsonNode row : rows) result.add(new ImportedLedgerEvent(
                    longField(row, "tranId"), stringField(row, "incomeType"), stringField(row, "asset"),
                    text(row, "symbol") == null ? "" : text(row, "symbol"),
                    decimalField(row, "income"), longField(row, "time")
                ));
                if (rows.size() < 1000) break;
            }
        });
        return result;
    }

    private void collectTradedSymbols(long from, long to, Credentials credentials, Set<String> symbols) {
        JsonNode rows = signedGet("/fapi/v1/allOrders", Map.of(
            "startTime", Long.toString(from), "endTime", Long.toString(to),
            "limit", "1000", "recvWindow", "5000"
        ), credentials);
        requireArray(rows);
        if (rows.size() == 1000) {
            splitRange(from, to, (start, end) -> collectTradedSymbols(start, end, credentials, symbols));
            return;
        }
        for (JsonNode row : rows) {
            if (decimalField(row, "executedQty").signum() > 0) symbols.add(stringField(row, "symbol"));
        }
    }

    private void collectTrades(String symbol, long from, long to, Credentials credentials, List<ImportedFill> result) {
        JsonNode rows = signedGet("/fapi/v1/userTrades", Map.of(
            "symbol", symbol, "startTime", Long.toString(from), "endTime", Long.toString(to),
            "limit", "1000", "recvWindow", "5000"
        ), credentials);
        requireArray(rows);
        if (rows.size() == 1000) {
            splitRange(from, to, (start, end) -> collectTrades(symbol, start, end, credentials, result));
            return;
        }
        for (JsonNode row : rows) result.add(new ImportedFill(
            longField(row, "id"), longField(row, "orderId"), stringField(row, "symbol"),
            stringField(row, "side"), stringField(row, "positionSide"),
            decimalField(row, "price"), decimalField(row, "qty"), decimalField(row, "quoteQty"),
            decimalField(row, "commission"), stringField(row, "commissionAsset"),
            decimalField(row, "realizedPnl"), longField(row, "time"), booleanField(row, "maker")
        ));
    }

    private void forEachSevenDayRange(InstantRange range, RangeConsumer consumer) {
        long cursor = range.from().toEpochMilli();
        long end = range.to().toEpochMilli();
        while (cursor <= end) {
            long boundary = Math.min(end, cursor + Duration.ofDays(7).toMillis() - 1);
            consumer.accept(cursor, boundary);
            cursor = boundary + 1;
        }
    }

    private void splitRange(long from, long to, RangeConsumer consumer) {
        if (from == to) throw new BinanceJournalClientException("BINANCE_RECENT_HISTORY_PAGE_OVERFLOW");
        long middle = from + (to - from) / 2;
        consumer.accept(from, middle);
        consumer.accept(middle + 1, to);
    }

    private void requireArray(JsonNode rows) {
        if (rows == null || !rows.isArray()) throw new BinanceJournalClientException("BINANCE_RECENT_HISTORY_INVALID");
    }

    private String stringField(JsonNode row, String field) {
        String value = text(row, field);
        if (value == null || value.isBlank()) throw new BinanceJournalClientException("BINANCE_RECENT_HISTORY_INVALID");
        return value;
    }

    private long longField(JsonNode row, String field) {
        try {
            return Long.parseLong(stringField(row, field));
        } catch (NumberFormatException exception) {
            throw new BinanceJournalClientException("BINANCE_RECENT_HISTORY_INVALID", exception);
        }
    }

    private BigDecimal decimalField(JsonNode row, String field) {
        try {
            return new BigDecimal(stringField(row, field));
        } catch (NumberFormatException exception) {
            throw new BinanceJournalClientException("BINANCE_RECENT_HISTORY_INVALID", exception);
        }
    }

    private boolean booleanField(JsonNode row, String field) {
        return Boolean.parseBoolean(stringField(row, field));
    }

    public record InstantRange(Instant from, Instant to) {
    }

    @FunctionalInterface
    private interface RangeConsumer {
        void accept(long from, long to);
    }

    private JsonNode signedGet(String path, Map<String, String> parameters, Credentials credentials) {
        return checkpoints == null ? signedGet(path, parameters, credentials, () -> { })
            : checkpoints.read(path, parameters, () -> signedGet(path, parameters, credentials, () -> { }));
    }

    private JsonNode signedGet(String path, Map<String, String> parameters, Credentials credentials,
                               Runnable beforeSend) {
        if (checkpoints != null) checkpoints.beforeRequest();
        // Admission precedes monthly quota reservation and signing. Never wait on
        // a permit with an already-expired Binance recvWindow signature.
        Permit permit = limiter == null ? null : limiter.reserve(path);
        try {
            beforeSend.run();
        } catch (RuntimeException exception) {
            if (permit != null) {
                try {
                    limiter.cancelUnsent(permit);
                } catch (RuntimeException cancellationFailure) {
                    // Retain the original local failure; stale weight expires conservatively.
                    exception.addSuppressed(cancellationFailure);
                }
            }
            throw exception;
        }
        Map<String, String> signed = new java.util.TreeMap<>(parameters);
        signed.put("timestamp", Long.toString(clock.millis()));
        String query = query(signed);
        String signature = hmac(query, credentials.apiSecret());
        return restClient.get()
            .uri(path + "?" + query + "&signature=" + signature)
            .header("X-MBX-APIKEY", credentials.apiKey())
            .header(HttpHeaders.ACCEPT, "application/json")
            .retrieve()
            .onStatus(status -> true, (request, response) -> {
                if (permit != null) limiter.observe(permit, response.getStatusCode().value(),
                    response.getHeaders().getFirst(permit.rule().header()),
                    response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER));
                if (response.getStatusCode().isError()) {
                    throw new RestClientResponseException("Binance request failed", response.getStatusCode().value(),
                        response.getStatusText(), response.getHeaders(), response.getBody().readAllBytes(),
                        StandardCharsets.UTF_8);
                }
            })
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

    private List<Map<String, String>> csvRows(byte[] archive, ArchiveKind kind) {
        try {
            byte[] csv = unzipIfNeeded(archive);
            String content = new String(csv, StandardCharsets.UTF_8).replace("\r\n", "\n");
            String[] lines = content.split("\n");
            if (lines.length == 0) throw new BinanceJournalClientException("BINANCE_ARCHIVE_INVALID");
            List<String> headers = splitCsv(lines[0]).stream().map(this::normalizeHeader).toList();
            if (!validArchiveHeaders(headers, kind)) throw new BinanceJournalClientException("BINANCE_ARCHIVE_INVALID");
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

    private boolean validArchiveHeaders(List<String> headers, ArchiveKind kind) {
        if (kind == ArchiveKind.TRADE) {
            return hasHeader(headers, "id", "tradeId", "Trade Id")
                && hasHeader(headers, "orderId", "Order Id")
                && hasHeader(headers, "symbol", "Symbol")
                && hasHeader(headers, "side", "Side")
                && hasHeader(headers, "price", "Price")
                && hasHeader(headers, "qty", "quantity", "Quantity")
                && hasHeader(headers, "quoteQty", "quoteQuantity", "Amount")
                && hasHeader(headers, "commission", "Fee")
                && hasHeader(headers, "commissionAsset", "Fee")
                && hasHeader(headers, "realizedPnl", "Realized Profit")
                && hasHeader(headers, "time", "executedAtEpochMs", "Time(UTC)");
        }
        return hasHeader(headers, "tranId", "transactionId", "Transaction ID")
            && hasHeader(headers, "incomeType", "type")
            && hasHeader(headers, "asset", "Asset")
            && hasHeader(headers, "income", "amount", "Amount")
            && hasHeader(headers, "time", "occurredAtEpochMs", "Date(UTC)");
    }

    private boolean hasHeader(List<String> headers, String... names) {
        for (String name : names) {
            if (headers.contains(name)) return true;
        }
        return false;
    }

    private enum ArchiveKind {
        TRADE, INCOME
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

    private BigDecimal monetaryNumber(Map<String, String> row, String directName, String compositeName) {
        String direct = row.get(directName);
        if (direct != null && !direct.isBlank()) return new BigDecimal(direct);
        String composite = required(row, compositeName).trim();
        int separator = composite.indexOf(' ');
        return new BigDecimal(separator < 0 ? composite : composite.substring(0, separator));
    }

    private String monetaryAsset(Map<String, String> row, String directName, String compositeName) {
        String direct = row.get(directName);
        if (direct != null && !direct.isBlank()) return direct;
        String composite = required(row, compositeName).trim();
        int separator = composite.lastIndexOf(' ');
        if (separator < 0 || separator == composite.length() - 1) {
            throw new BinanceJournalClientException("BINANCE_ARCHIVE_FIELD_MISSING");
        }
        return composite.substring(separator + 1);
    }

    private long epochMillis(Map<String, String> row, String... names) {
        String value = required(row, names).trim();
        if (value.matches("\\d+")) return new BigDecimal(value).longValueExact();
        return LocalDateTime.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
            .toInstant(ZoneOffset.UTC)
            .toEpochMilli();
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

    private String value(Map<String, String> row, List<String> names, String fallback) {
        for (String name : names) {
            String value = row.get(name);
            if (value != null && !value.isBlank()) return value;
        }
        return fallback;
    }

    private String normalizeHeader(String value) {
        return value.replace("\uFEFF", "").trim();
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
