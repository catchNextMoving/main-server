package wcwdfu.weasel.tradingjournal.infra.binance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.Credentials;

class BinanceWalletUserDataClientTest {

    @org.junit.jupiter.api.Test
    void rateLimitAdmissionIsNotMisclassifiedAsUnsafeOrInvalidPermissions() {
        var limiter = org.mockito.Mockito.mock(wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter.class);
        org.mockito.Mockito.when(limiter.requestLease()).thenReturn(Duration.ofSeconds(60));
        org.mockito.Mockito.when(limiter.reserve("/sapi/v1/account/apiRestrictions"))
            .thenThrow(new wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException(
                "BINANCE_RATE_LIMIT_WAIT", Instant.now().plusSeconds(60)));
        var client = new BinanceWalletUserDataClient(baseUrl, Duration.ofSeconds(2), Clock.systemUTC(), limiter);
        assertThatThrownBy(() -> client.validateReadOnlyPermission(new Credentials("key", "secret")))
            .isInstanceOf(wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException.class);
    }

    private HttpServer server;
    private String baseUrl;

    @BeforeEach
    void startServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void acceptsAReadOnlyKeyWithoutTradingOrWithdrawalPermission() {
        List<String> queries = new ArrayList<>();
        server.createContext("/sapi/v1/account/apiRestrictions", exchange -> {
            queries.add(exchange.getRequestURI().getRawQuery());
            respond(exchange, "{\"enableReading\":true,\"enableFutures\":false,"
                + "\"enableWithdrawals\":false,\"enableSpotAndMarginTrading\":false}");
        });

        client().validateReadOnlyPermission(new Credentials("read-key", "top-secret"));

        assertThat(queries).singleElement().asString()
            .contains("recvWindow=5000", "timestamp=1000", "signature=")
            .doesNotContain("top-secret");
    }

    @Test
    void rejectsEveryEnabledWritePermissionAndReportsItsFieldName() {
        AtomicReference<String> enabledField = new AtomicReference<>();
        server.createContext("/sapi/v1/account/apiRestrictions", exchange -> {
            String field = enabledField.get();
            String extra = List.of("enableWithdrawals", "enableSpotAndMarginTrading", "enableFutures")
                .contains(field) ? "" : ",\"" + field + "\":true";
            respond(exchange, "{\"enableReading\":true,\"enableWithdrawals\":"
                + "enableWithdrawals".equals(field) + ",\"enableSpotAndMarginTrading\":"
                + "enableSpotAndMarginTrading".equals(field) + ",\"enableFutures\":"
                + "enableFutures".equals(field) + extra + "}");
        });
        for (String field : List.of("enableWithdrawals", "enableSpotAndMarginTrading", "enableFutures",
            "enableMargin", "enableInternalTransfer", "permitsUniversalTransfer", "enableVanillaOptions",
            "enableFixApiTrade", "enablePortfolioMarginTrading")) {
            enabledField.set(field);

            assertThatThrownBy(() -> client().validateReadOnlyPermission(new Credentials("key", "secret")))
                .isInstanceOfSatisfying(BinanceUnsafeApiKeyPermissionsException.class,
                    exception -> assertThat(exception.getEnabledPermissions()).containsExactly(field));
        }
    }

    @Test
    void rejectsMissingCorePermissionFieldsInsteadOfAssumingTheyAreDisabled() {
        server.createContext("/sapi/v1/account/apiRestrictions", exchange ->
            respond(exchange, "{\"enableReading\":true}"));

        assertThatThrownBy(() -> client().validateReadOnlyPermission(new Credentials("key", "secret")))
            .isInstanceOfSatisfying(BinanceJournalClientException.class,
                exception -> assertThat(exception.getCode()).isEqualTo("BINANCE_API_KEY_PERMISSIONS_INVALID"));
    }

    @Test
    void rejectsMalformedWritePermissionInsteadOfTreatingItAsFalse() {
        server.createContext("/sapi/v1/account/apiRestrictions", exchange -> respond(exchange,
            "{\"enableReading\":true,\"enableWithdrawals\":false,"
                + "\"enableSpotAndMarginTrading\":false,\"enableFutures\":false,"
                + "\"enableInternalTransfer\":\"unknown\"}"));

        assertThatThrownBy(() -> client().validateReadOnlyPermission(new Credentials("key", "secret")))
            .isInstanceOfSatisfying(BinanceJournalClientException.class,
                exception -> assertThat(exception.getCode()).isEqualTo("BINANCE_API_KEY_PERMISSIONS_INVALID"));
    }

    @Test
    void paginatesDepositHistoryAndDoesNotRetainAddressFields() {
        List<String> queries = new ArrayList<>();
        server.createContext("/sapi/v1/capital/deposit/hisrec", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            queries.add(query);
            if (query.contains("offset=0")) {
                String item = "{\"id\":\"d1\",\"coin\":\"USDT\",\"amount\":\"1.25\","
                    + "\"status\":1,\"network\":\"TRX\",\"txId\":\"tx\","
                    + "\"address\":\"must-not-be-retained\",\"insertTime\":1000,\"completeTime\":2000}";
                respond(exchange, "[" + String.join(",", java.util.Collections.nCopies(1_000, item)) + "]");
            } else {
                respond(exchange, "[]");
            }
        });

        var result = client().deposits(
            Instant.ofEpochMilli(10), Instant.ofEpochMilli(20), new Credentials("key", "secret")
        );

        assertThat(result).hasSize(1_000);
        assertThat(result.getFirst().recordId()).isEqualTo("d1");
        assertThat(result.getFirst().statusNormalized()).isEqualTo("COMPLETED");
        assertThat(result.getFirst().occurredAt()).isEqualTo(Instant.ofEpochMilli(1_000));
        assertThat(result.getFirst().getClass().getRecordComponents())
            .extracting(java.lang.reflect.RecordComponent::getName)
            .doesNotContain("address", "addressTag");
        assertThat(queries).hasSize(2);
        assertThat(queries.getFirst()).contains(
            "startTime=10", "endTime=20", "limit=1000", "offset=0", "includeSource=false"
        );
        assertThat(queries.getLast()).contains("offset=1000");
    }

    @Test
    void parsesWithdrawalFeeStatusAndUtcTimestamps() {
        server.createContext("/sapi/v1/capital/withdraw/history", exchange -> respond(exchange, """
            [{"id":"w1","coin":"BTC","amount":"0.25","transactionFee":"0.0001",
              "status":6,"network":"BTC","txId":"withdraw-tx","address":"hidden",
              "applyTime":"2026-09-20 01:02:03","completeTime":"2026-09-20 01:03:04"}]
            """));

        var result = client().withdrawals(
            Instant.parse("2026-09-20T00:00:00Z"), Instant.parse("2026-09-21T00:00:00Z"),
            new Credentials("key", "secret")
        );

        assertThat(result).singleElement().satisfies(transaction -> {
            assertThat(transaction.withdrawalFee()).isEqualByComparingTo("0.0001");
            assertThat(transaction.statusNormalized()).isEqualTo("COMPLETED");
            assertThat(transaction.occurredAt()).isEqualTo(Instant.parse("2026-09-20T01:02:03Z"));
            assertThat(transaction.completedAt()).isEqualTo(Instant.parse("2026-09-20T01:03:04Z"));
        });
    }

    private BinanceWalletUserDataClient client() {
        return new BinanceWalletUserDataClient(
            baseUrl, Duration.ofSeconds(2), Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC)
        );
    }

    private void respond(com.sun.net.httpserver.HttpExchange exchange, String json) throws java.io.IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
