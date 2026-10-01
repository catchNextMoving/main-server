package wcwdfu.weasel.tradingjournal.infra.binance;

import java.math.BigDecimal;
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
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter;
import wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter.Permit;
import tools.jackson.databind.JsonNode;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedWalletTransaction;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.Credentials;

@Component
public class BinanceWalletUserDataClient {

    static final int PAGE_LIMIT = 1_000;
    private static final DateTimeFormatter BINANCE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final List<String> WRITE_PERMISSIONS = List.of(
        "enableWithdrawals", "enableSpotAndMarginTrading", "enableFutures", "enableMargin",
        "enableInternalTransfer", "permitsUniversalTransfer", "enableVanillaOptions",
        "enableFixApiTrade", "enablePortfolioMarginTrading"
    );

    private final RestClient restClient;
    private final Clock clock;
    private final BinanceRequestWeightLimiter limiter;
    private final BinanceSyncRequestCheckpoint checkpoints;

    @Autowired
    public BinanceWalletUserDataClient(
        @Value("${app.trading-journal.wallet-base-url:https://api.binance.com}") String baseUrl,
        @Value("${app.trading-journal.request-timeout:20s}") Duration requestTimeout,
        BinanceRequestWeightLimiter limiter,
        BinanceSyncRequestCheckpoint checkpoints
    ) {
        this(baseUrl, requestTimeout, Clock.systemUTC(), limiter, checkpoints);
    }

    BinanceWalletUserDataClient(String baseUrl, Duration requestTimeout, Clock clock) {
        this(baseUrl, requestTimeout, clock, null, null);
    }

    BinanceWalletUserDataClient(String baseUrl, Duration requestTimeout, Clock clock, BinanceRequestWeightLimiter limiter) {
        this(baseUrl, requestTimeout, clock, limiter, null);
    }

    BinanceWalletUserDataClient(String baseUrl, Duration requestTimeout, Clock clock, BinanceRequestWeightLimiter limiter,
                                BinanceSyncRequestCheckpoint checkpoints) {
        if (limiter != null && requestTimeout.compareTo(limiter.requestLease()) >= 0) {
            throw new IllegalArgumentException("Binance HTTP timeout must be shorter than the request lease.");
        }
        this.clock = clock;
        this.limiter = limiter;
        this.checkpoints = checkpoints;
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory();
        factory.setReadTimeout(requestTimeout);
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    public void validateReadOnlyPermission(Credentials credentials) {
        JsonNode response;
        try {
            response = signedGet("/sapi/v1/account/apiRestrictions", Map.of("recvWindow", "5000"), credentials);
        } catch (RestClientException exception) {
            throw new BinanceJournalClientException("BINANCE_API_KEY_PERMISSION_CHECK_FAILED", exception);
        }
        if (response == null) throw new BinanceJournalClientException("BINANCE_API_KEY_PERMISSIONS_INVALID");
        for (String required : List.of("enableWithdrawals", "enableSpotAndMarginTrading", "enableFutures")) {
            if (!response.has(required) || !response.path(required).isBoolean()) {
                throw new BinanceJournalClientException("BINANCE_API_KEY_PERMISSIONS_INVALID");
            }
        }
        for (String permission : WRITE_PERMISSIONS) {
            if (response.has(permission) && !response.path(permission).isBoolean()) {
                throw new BinanceJournalClientException("BINANCE_API_KEY_PERMISSIONS_INVALID");
            }
        }
        List<String> enabled = WRITE_PERMISSIONS.stream()
            .filter(permission -> response.path(permission).asBoolean(false))
            .toList();
        if (!enabled.isEmpty()) throw new BinanceUnsafeApiKeyPermissionsException(enabled);
        if (!response.path("enableReading").asBoolean(false)) {
            throw new BinanceJournalClientException("BINANCE_WALLET_READING_REQUIRED");
        }
    }

    public List<ImportedWalletTransaction> deposits(Instant from, Instant to, Credentials credentials) {
        return history("DEPOSIT", "/sapi/v1/capital/deposit/hisrec", from, to, credentials);
    }

    public List<ImportedWalletTransaction> withdrawals(Instant from, Instant to, Credentials credentials) {
        return history("WITHDRAWAL", "/sapi/v1/capital/withdraw/history", from, to, credentials);
    }

    private List<ImportedWalletTransaction> history(
        String direction,
        String path,
        Instant from,
        Instant to,
        Credentials credentials
    ) {
        List<ImportedWalletTransaction> result = new ArrayList<>();
        int offset = 0;
        while (true) {
            Map<String, String> parameters = new TreeMap<>();
            parameters.put("startTime", Long.toString(from.toEpochMilli()));
            parameters.put("endTime", Long.toString(to.toEpochMilli()));
            parameters.put("offset", Integer.toString(offset));
            parameters.put("limit", Integer.toString(PAGE_LIMIT));
            parameters.put("recvWindow", "5000");
            if ("DEPOSIT".equals(direction)) parameters.put("includeSource", "false");
            JsonNode response = signedGet(path, parameters, credentials);
            if (response == null || !response.isArray()) {
                throw new BinanceJournalClientException("BINANCE_WALLET_RESPONSE_INVALID");
            }
            List<ImportedWalletTransaction> page = new ArrayList<>();
            response.forEach(node -> page.add(parse(direction, node)));
            result.addAll(page);
            if (page.size() < PAGE_LIMIT) return List.copyOf(result);
            offset += PAGE_LIMIT;
        }
    }

    private ImportedWalletTransaction parse(String direction, JsonNode node) {
        String recordId = requiredText(node, "id");
        String asset = requiredText(node, "coin");
        BigDecimal amount = new BigDecimal(requiredText(node, "amount"));
        int status = node.path("status").asInt(Integer.MIN_VALUE);
        if (status == Integer.MIN_VALUE) throw new BinanceJournalClientException("BINANCE_WALLET_FIELD_MISSING");
        String network = optionalText(node, "network");
        String txId = optionalText(node, "txId");
        if ("DEPOSIT".equals(direction)) {
            Instant occurredAt = Instant.ofEpochMilli(requiredLong(node, "insertTime"));
            Instant completedAt = optionalEpochMillis(node, "completeTime");
            return new ImportedWalletTransaction(
                direction, recordId, asset, amount, null, network, Integer.toString(status),
                depositStatus(status), txId, occurredAt, completedAt
            );
        }
        Instant occurredAt = parseUtc(requiredText(node, "applyTime"));
        String completed = optionalText(node, "completeTime");
        return new ImportedWalletTransaction(
            direction, recordId, asset, amount, optionalDecimal(node, "transactionFee"), network,
            Integer.toString(status), withdrawalStatus(status), txId, occurredAt,
            completed == null ? null : parseUtc(completed)
        );
    }

    private String depositStatus(int status) {
        return switch (status) {
            case 0 -> "PENDING";
            case 1 -> "COMPLETED";
            case 2 -> "REJECTED";
            case 6 -> "CREDITED_LOCKED";
            case 7 -> "WRONG_DEPOSIT";
            case 8 -> "AWAITING_CONFIRMATION";
            default -> "UNKNOWN";
        };
    }

    private String withdrawalStatus(int status) {
        return switch (status) {
            case 0 -> "EMAIL_SENT";
            case 2 -> "AWAITING_APPROVAL";
            case 3 -> "REJECTED";
            case 4 -> "PROCESSING";
            case 6 -> "COMPLETED";
            default -> "UNKNOWN";
        };
    }

    private JsonNode signedGet(String path, Map<String, String> parameters, Credentials credentials) {
        return checkpoints == null ? sendSignedGet(path, parameters, credentials)
            : checkpoints.read(path, parameters, () -> sendSignedGet(path, parameters, credentials));
    }

    private JsonNode sendSignedGet(String path, Map<String, String> parameters, Credentials credentials) {
        if (checkpoints != null) checkpoints.beforeRequest();
        Permit permit = limiter == null ? null : limiter.reserve(path);
        Map<String, String> signed = new TreeMap<>(parameters);
        signed.put("timestamp", Long.toString(clock.millis()));
        String query = signed.entrySet().stream()
            .map(entry -> encode(entry.getKey()) + "=" + encode(entry.getValue()))
            .collect(java.util.stream.Collectors.joining("&"));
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

    private String requiredText(JsonNode node, String field) {
        String value = optionalText(node, field);
        if (value == null) throw new BinanceJournalClientException("BINANCE_WALLET_FIELD_MISSING");
        return value;
    }

    private String optionalText(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull() || value.asText().isBlank()) return null;
        return value.asText();
    }

    private long requiredLong(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        if (value == null || value.isNull() || !value.canConvertToLong()) {
            throw new BinanceJournalClientException("BINANCE_WALLET_FIELD_MISSING");
        }
        return value.asLong();
    }

    private Instant optionalEpochMillis(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.get(field);
        return value == null || value.isNull() || !value.canConvertToLong()
            ? null
            : Instant.ofEpochMilli(value.asLong());
    }

    private BigDecimal optionalDecimal(JsonNode node, String field) {
        String value = optionalText(node, field);
        return value == null ? null : new BigDecimal(value);
    }

    private Instant parseUtc(String value) {
        return LocalDateTime.parse(value, BINANCE_TIME).toInstant(ZoneOffset.UTC);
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
}
