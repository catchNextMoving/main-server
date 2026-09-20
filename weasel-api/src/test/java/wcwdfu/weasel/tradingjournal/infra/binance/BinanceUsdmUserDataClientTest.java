package wcwdfu.weasel.tradingjournal.infra.binance;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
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

    private BinanceUsdmUserDataClient client() {
        return new BinanceUsdmUserDataClient(
            baseUrl, Duration.ofSeconds(2), Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC)
        );
    }
}
