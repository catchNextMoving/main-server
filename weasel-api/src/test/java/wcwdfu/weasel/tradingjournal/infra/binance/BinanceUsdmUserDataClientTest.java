package wcwdfu.weasel.tradingjournal.infra.binance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.Credentials;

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

    private BinanceUsdmUserDataClient client() {
        return new BinanceUsdmUserDataClient(
            baseUrl, Duration.ofSeconds(2), Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC)
        );
    }
}
