package wcwdfu.weasel.tradingjournal.infra.binance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter;
import wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.Credentials;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.InstantRange;

class BinanceUsdmUserDataClientTest {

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
    void signsArchiveRequestWithoutExposingSecret() {
        AtomicReference<String> query = new AtomicReference<>();
        AtomicReference<String> apiKey = new AtomicReference<>();
        server.createContext("/fapi/v1/trade/asyn", exchange -> {
            query.set(exchange.getRequestURI().getRawQuery());
            apiKey.set(exchange.getRequestHeaders().getFirst("X-MBX-APIKEY"));
            byte[] body = "{\"downloadId\":\"fixture-id\"}".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        BinanceUsdmUserDataClient client = client();

        String id = client.requestArchive("TRADE", 1, 2, new Credentials("key", "top-secret"));

        assertThat(id).isEqualTo("fixture-id");
        assertThat(apiKey.get()).isEqualTo("key");
        assertThat(query.get()).contains("startTime=1", "endTime=2", "timestamp=1000", "signature=");
        assertThat(query.get()).doesNotContain("top-secret");
    }

    @Test
    void refusedAdmissionDoesNotSendHttpOrReserveMonthlyQuota() {
        var limiter = org.mockito.Mockito.mock(BinanceRequestWeightLimiter.class);
        org.mockito.Mockito.when(limiter.requestLease()).thenReturn(Duration.ofSeconds(60));
        org.mockito.Mockito.when(limiter.reserve("/fapi/v1/trade/asyn"))
            .thenThrow(new BinanceRateLimitException("BINANCE_RATE_LIMIT_WAIT", Instant.now().plusSeconds(60)));
        AtomicInteger requests = new AtomicInteger();
        AtomicInteger quotaReservations = new AtomicInteger();
        server.createContext("/fapi/v1/trade/asyn", exchange -> {
            requests.incrementAndGet();
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        var client = new BinanceUsdmUserDataClient(baseUrl, Duration.ofSeconds(2), Clock.systemUTC(), limiter);
        assertThatThrownBy(() -> client.requestArchive("TRADE", 1, 2, new Credentials("key", "secret"),
            quotaReservations::incrementAndGet)).isInstanceOf(BinanceRateLimitException.class);
        assertThat(requests.get()).isZero();
        assertThat(quotaReservations.get()).isZero();
    }

    @Test
    void forwardsErrorResponseHeadersBeforeDefaultErrorMapping() {
        var limiter = org.mockito.Mockito.mock(BinanceRequestWeightLimiter.class);
        org.mockito.Mockito.when(limiter.requestLease()).thenReturn(Duration.ofSeconds(60));
        var permit = new BinanceRequestWeightLimiter.Permit("fixture", "/fapi/v1/trade/asyn",
            new BinanceRequestWeightLimiter.Rule("fapi", 1000, 2160, Duration.ofMinutes(1), "X-MBX-USED-WEIGHT-1M"));
        org.mockito.Mockito.when(limiter.reserve("/fapi/v1/trade/asyn")).thenReturn(permit);
        org.mockito.Mockito.doThrow(new BinanceRateLimitException("BINANCE_RATE_LIMIT_WAIT", Instant.now().plusSeconds(17)))
            .when(limiter).observe(permit, 429, "2400", "17");
        server.createContext("/fapi/v1/trade/asyn", exchange -> {
            exchange.getResponseHeaders().add("X-MBX-USED-WEIGHT-1M", "2400");
            exchange.getResponseHeaders().add("Retry-After", "17");
            exchange.sendResponseHeaders(429, -1);
            exchange.close();
        });
        var client = new BinanceUsdmUserDataClient(baseUrl, Duration.ofSeconds(2), Clock.systemUTC(), limiter);
        assertThatThrownBy(() -> client.requestArchive("TRADE", 1, 2, new Credentials("key", "secret")))
            .isInstanceOf(BinanceRateLimitException.class);
        org.mockito.Mockito.verify(limiter).observe(permit, 429, "2400", "17");
    }

    @Test
    void readsTheSameAccountAliasFromEveryBalanceAsset() {
        server.createContext("/fapi/v3/balance", exchange -> {
            byte[] body = ("[{\"asset\":\"USDT\",\"accountAlias\":\"SgsR\"},"
                + "{\"asset\":\"USDC\",\"accountAlias\":\"SgsR\"}]")
                .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        assertThat(client().accountAlias(new Credentials("key", "secret"))).isEqualTo("SgsR");
    }

    @Test
    void rejectsMissingAccountAliasInsteadOfAllowingUnidentifiedRegistration() {
        server.createContext("/fapi/v3/balance", exchange -> {
            byte[] body = "[{\"asset\":\"USDT\"}]".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });

        assertThatThrownBy(() -> client().accountAlias(new Credentials("key", "secret")))
            .isInstanceOf(BinanceJournalClientException.class)
            .hasMessage("BINANCE_ACCOUNT_ALIAS_MISSING");
    }

    @Test
    void parsesTradeAndIncomeCsvWithDecimalPrecision() {
        BinanceUsdmUserDataClient client = client();
        byte[] trades = ("id,orderId,symbol,side,positionSide,price,qty,quoteQty,commission,commissionAsset,realizedPnl,time,maker\n"
            + "1,2,BTCUSDT,BUY,BOTH,123.123456789012345678,0.1,12.312345678901234568,0.001,USDT,0,1000,true\n")
            .getBytes(StandardCharsets.UTF_8);
        byte[] income = ("tranId,incomeType,asset,symbol,income,time\n"
            + "9,FUNDING_FEE,USDT,BTCUSDT,-0.123456789012345678,2000\n")
            .getBytes(StandardCharsets.UTF_8);

        assertThat(client.parseTradeArchive(trades).getFirst().price().toPlainString())
            .isEqualTo("123.123456789012345678");
        assertThat(client.parseIncomeArchive(income).getFirst().amount().toPlainString())
            .isEqualTo("-0.123456789012345678");
    }

    @Test
    void parsesHumanReadableTradeArchiveHeadersReturnedByBinance() {
        BinanceUsdmUserDataClient client = client();
        byte[] trades = ("\uFEFFUid,Time(UTC),Symbol,Side,Position Side,Price,Quantity,Amount,Fee,"
            + "Realized Profit,Buyer,Maker,Trade Id,Order Id\n"
            + "1,2025-01-02 03:04:05,BTCUSDT,BUY,BOTH,100.5,0.2,20.1,0.01 USDT,0E-8,true,false,9,10\n")
            .getBytes(StandardCharsets.UTF_8);

        var fill = client.parseTradeArchive(trades).getFirst();

        assertThat(fill.tradeId()).isEqualTo(9);
        assertThat(fill.orderId()).isEqualTo(10);
        assertThat(fill.quoteQuantity()).isEqualByComparingTo("20.1");
        assertThat(fill.commission()).isEqualByComparingTo("0.01");
        assertThat(fill.commissionAsset()).isEqualTo("USDT");
        assertThat(fill.executedAtEpochMs()).isEqualTo(Instant.parse("2025-01-02T03:04:05Z").toEpochMilli());
    }

    @Test
    void parsesHumanReadableIncomeArchiveHeadersReturnedByBinance() {
        BinanceUsdmUserDataClient client = client();
        byte[] income = ("\uFEFFDate(UTC),type,Amount,Asset,Symbol,Transaction ID\n"
            + "2025-01-02 03:04:05,FUNDING_FEE,-0.25,USDT,BTCUSDT,11\n")
            .getBytes(StandardCharsets.UTF_8);

        var event = client.parseIncomeArchive(income).getFirst();

        assertThat(event.transactionId()).isEqualTo(11);
        assertThat(event.incomeType()).isEqualTo("FUNDING_FEE");
        assertThat(event.amount()).isEqualByComparingTo("-0.25");
        assertThat(event.occurredAtEpochMs()).isEqualTo(Instant.parse("2025-01-02T03:04:05Z").toEpochMilli());
    }

    @Test
    void acceptsValidHeaderOnlyArchivesAsEmptyPeriods() throws Exception {
        BinanceUsdmUserDataClient client = client();
        byte[] trades = ("Uid,Time(UTC),Symbol,Side,Position Side,Price,Quantity,Amount,Fee,"
            + "Realized Profit,Buyer,Maker,Trade Id,Order Id\n").getBytes(StandardCharsets.UTF_8);
        byte[] income = "Date(UTC),type,Amount,Asset,Symbol,Transaction ID\n"
            .getBytes(StandardCharsets.UTF_8);

        assertThat(client.parseTradeArchive(trades)).isEmpty();
        assertThat(client.parseIncomeArchive(income)).isEmpty();
        assertThat(client.parseTradeArchive(zip(trades))).isEmpty();
        assertThat(client.parseIncomeArchive(zip(income))).isEmpty();
        byte[] apiTrades = ("id,orderId,symbol,side,price,qty,quoteQty,commission,commissionAsset,realizedPnl,time")
            .getBytes(StandardCharsets.UTF_8);
        byte[] apiIncome = "\uFEFFtranId,incomeType,asset,income,time\r\n\r\n"
            .getBytes(StandardCharsets.UTF_8);
        assertThat(client.parseTradeArchive(apiTrades)).isEmpty();
        assertThat(client.parseIncomeArchive(apiIncome)).isEmpty();
        assertThat(client.parseTradeArchive(zip(apiTrades))).isEmpty();
        assertThat(client.parseIncomeArchive(zip(apiIncome))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n", "\r\n", "  ", "No data", "<html>Error</html>",
        "time,symbol\n", "Date(UTC),type\n", "PK"})
    void rejectsMissingOrMalformedArchiveHeadersInsteadOfTreatingThemAsEmpty(String content) throws Exception {
        BinanceUsdmUserDataClient client = client();
        byte[] archive = content.getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> client.parseTradeArchive(archive))
            .isInstanceOf(BinanceJournalClientException.class)
            .hasMessage("BINANCE_ARCHIVE_INVALID");
        assertThatThrownBy(() -> client.parseIncomeArchive(archive))
            .isInstanceOf(BinanceJournalClientException.class)
            .hasMessage("BINANCE_ARCHIVE_INVALID");
        assertThatThrownBy(() -> client.parseTradeArchive(zip(archive)))
            .isInstanceOf(BinanceJournalClientException.class)
            .hasMessage("BINANCE_ARCHIVE_INVALID");
        assertThatThrownBy(() -> client.parseIncomeArchive(zip(archive)))
            .isInstanceOf(BinanceJournalClientException.class)
            .hasMessage("BINANCE_ARCHIVE_INVALID");
    }

    @Test
    void acceptsOnlyKnownHttpsArchiveHostsOrTheConfiguredBaseHost() {
        BinanceUsdmUserDataClient client = client();

        assertThat(client.isTrustedArchiveUri(URI.create(
            "https://d11ggcthlh2gdm.cloudfront.net/archive.csv?token=signed"
        ))).isTrue();
        assertThat(client.isTrustedArchiveUri(URI.create("https://download.binance.com/archive.csv")))
            .isTrue();
        assertThat(client.isTrustedArchiveUri(URI.create("https://evil.example/archive.csv")))
            .isFalse();
        assertThat(client.isTrustedArchiveUri(URI.create("http://d11ggcthlh2gdm.cloudfront.net/archive.csv")))
            .isFalse();
    }

    @Test
    void discoversSymbolsAndReadsIndividualTradeIdsFromRecentRestHistory() {
        server.createContext("/fapi/v1/allOrders", exchange -> respond(exchange,
            "[{\"symbol\":\"ARBUSDT\",\"executedQty\":\"1.5\"},"
                + "{\"symbol\":\"BTCUSDT\",\"executedQty\":\"0\"}]"));
        server.createContext("/fapi/v1/userTrades", exchange -> respond(exchange,
            "[{\"id\":42,\"orderId\":99,\"symbol\":\"ARBUSDT\",\"side\":\"BUY\","
                + "\"positionSide\":\"SHORT\",\"price\":\"1.25\",\"qty\":\"1.5\","
                + "\"quoteQty\":\"1.875\",\"commission\":\"0.01\","
                + "\"commissionAsset\":\"USDT\",\"realizedPnl\":\"-0.2\","
                + "\"time\":1000,\"maker\":false}]"));
        Credentials credentials = new Credentials("key", "secret");
        InstantRange range = new InstantRange(Instant.ofEpochMilli(1_000), Instant.ofEpochMilli(2_000));

        assertThat(client().tradedSymbols(range, credentials)).containsExactly("ARBUSDT");
        var fills = client().trades("ARBUSDT", range, credentials);
        assertThat(fills).hasSize(1);
        assertThat(fills.getFirst().tradeId()).isEqualTo(42);
        assertThat(fills.getFirst().positionSide()).isEqualTo("SHORT");
    }

    @Test
    void splitsAFullTradePageInsteadOfSilentlyLosingOlderRows() {
        AtomicInteger requests = new AtomicInteger();
        String fullPage = "[" + "{\"id\":1},".repeat(999) + "{\"id\":1}]";
        server.createContext("/fapi/v1/userTrades", exchange -> {
            requests.incrementAndGet();
            String query = exchange.getRequestURI().getRawQuery();
            respond(exchange, query.contains("endTime=1000") ? fullPage : "[]");
        });
        InstantRange range = new InstantRange(Instant.ofEpochMilli(1_000), Instant.ofEpochMilli(1_000));

        assertThatThrownBy(() -> client().trades("ARBUSDT", range, new Credentials("key", "secret")))
            .isInstanceOf(BinanceJournalClientException.class)
            .hasMessage("BINANCE_RECENT_HISTORY_PAGE_OVERFLOW");
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test
    void readsBothHalvesWhenATradePageIsFull() {
        AtomicInteger requests = new AtomicInteger();
        String fullPage = "[" + "{\"id\":1},".repeat(999) + "{\"id\":1}]";
        server.createContext("/fapi/v1/userTrades", exchange -> {
            requests.incrementAndGet();
            String query = exchange.getRequestURI().getRawQuery();
            if (query.contains("startTime=1000") && query.contains("endTime=2000")) {
                respond(exchange, fullPage);
                return;
            }
            long id = query.contains("endTime=1500") ? 1 : 2;
            respond(exchange, "[{\"id\":" + id + ",\"orderId\":9,\"symbol\":\"ARBUSDT\","
                + "\"side\":\"BUY\",\"positionSide\":\"SHORT\",\"price\":\"1\","
                + "\"qty\":\"1\",\"quoteQty\":\"1\",\"commission\":\"0\","
                + "\"commissionAsset\":\"USDT\",\"realizedPnl\":\"0\","
                + "\"time\":1000,\"maker\":false}]");
        });

        var fills = client().trades("ARBUSDT", new InstantRange(
            Instant.ofEpochMilli(1_000), Instant.ofEpochMilli(2_000)
        ), new Credentials("key", "secret"));

        assertThat(fills).extracting(fill -> fill.tradeId()).containsExactly(1L, 2L);
        assertThat(requests.get()).isEqualTo(3);
    }

    @Test
    void readsTheNextIncomePageWhenTheFirstPageIsFull() {
        AtomicInteger requests = new AtomicInteger();
        String row = "{\"tranId\":1,\"incomeType\":\"FUNDING_FEE\",\"asset\":\"USDT\","
            + "\"symbol\":\"ARBUSDT\",\"income\":\"-0.01\",\"time\":1000}";
        server.createContext("/fapi/v1/income", exchange -> {
            requests.incrementAndGet();
            respond(exchange, exchange.getRequestURI().getRawQuery().contains("page=1")
                ? "[" + (row + ",").repeat(999) + row + "]"
                : "[{\"tranId\":2,\"incomeType\":\"FUNDING_FEE\",\"asset\":\"USDT\","
                    + "\"symbol\":\"ARBUSDT\",\"income\":\"-0.02\",\"time\":2000}]");
        });

        var events = client().income(new InstantRange(
            Instant.ofEpochMilli(1_000), Instant.ofEpochMilli(2_000)
        ), new Credentials("key", "secret"));

        assertThat(events).hasSize(1_001);
        assertThat(events.getLast().transactionId()).isEqualTo(2);
        assertThat(requests.get()).isEqualTo(2);
    }

    private void respond(com.sun.net.httpserver.HttpExchange exchange, String json) throws java.io.IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private byte[] zip(byte[] csv) throws java.io.IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (ZipOutputStream archive = new ZipOutputStream(output)) {
            archive.putNextEntry(new ZipEntry("archive.csv"));
            archive.write(csv);
            archive.closeEntry();
        }
        return output.toByteArray();
    }

    private BinanceUsdmUserDataClient client() {
        return new BinanceUsdmUserDataClient(
            baseUrl, Duration.ofSeconds(2), Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC)
        );
    }
}
