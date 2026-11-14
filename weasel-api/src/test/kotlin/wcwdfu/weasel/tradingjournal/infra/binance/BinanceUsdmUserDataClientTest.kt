package wcwdfu.weasel.tradingjournal.infra.binance

import java.io.IOException
import org.assertj.core.api.iterable.ThrowingExtractor
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedLedgerEvent
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedFill
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.URI
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter
import wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.Credentials
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.InstantRange

import com.sun.net.httpserver.HttpServer

class BinanceUsdmUserDataClientTest {
    private var server: HttpServer? = null
    private var baseUrl: kotlin.String? = null

    @BeforeEach
    @kotlin.Throws(java.lang.Exception::class)
    fun startServer() {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server!!.start()
        baseUrl = "http://127.0.0.1:" + server!!.getAddress().getPort()
    }

    @AfterEach
    fun stopServer() { server!!.stop(0) }

    @org.junit.jupiter.api.Test
    fun signsArchiveRequestWithoutExposingSecret() {
        val query: AtomicReference<kotlin.String?> = AtomicReference<kotlin.String?>()
        val apiKey: AtomicReference<kotlin.String?> = AtomicReference<kotlin.String?>()
        server!!.createContext("/fapi/v1/trade/asyn", { exchange ->
            query.set(exchange.getRequestURI().getRawQuery())
            apiKey.set(exchange.getRequestHeaders().getFirst("X-MBX-APIKEY"))
            val body: ByteArray = "{\"downloadId\":\"fixture-id\"}".toByteArray(java.nio.charset.StandardCharsets.UTF_8)
            exchange.getResponseHeaders().add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.getResponseBody().write(body)
            exchange.close()
        })
        val client = client()

        val id = client.requestArchive("TRADE", 1, 2, BinanceUsdmUserDataClient.Credentials("key", "top-secret"))

        org.assertj.core.api.Assertions.assertThat(id).isEqualTo("fixture-id")
        org.assertj.core.api.Assertions.assertThat(apiKey.get()).isEqualTo("key")
        org.assertj.core.api.Assertions.assertThat(query.get())
            .contains("startTime=1", "endTime=2", "timestamp=1000", "signature=")
        org.assertj.core.api.Assertions.assertThat(query.get()).doesNotContain("top-secret")
    }

    @org.junit.jupiter.api.Test
    fun refusedAdmissionDoesNotSendHttpOrReserveMonthlyQuota() {
        val limiter: wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter =
            org.mockito.Mockito.mock<wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter>(wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter::class.java)
        org.mockito.kotlin.whenever(limiter.requestLease())
            .thenReturn(java.time.Duration.ofSeconds(60))
        org.mockito.kotlin.whenever(
            limiter.reserve(
                "/fapi/v1/trade/asyn"
            )
        )
            .thenThrow(
                wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException(
                    "BINANCE_RATE_LIMIT_WAIT",
                    Instant.now().plusSeconds(60)
                )
            )
        val requests: AtomicInteger = AtomicInteger()
        val quotaReservations: AtomicInteger = AtomicInteger()
        server!!.createContext("/fapi/v1/trade/asyn", { exchange ->
            requests.incrementAndGet()
            exchange.sendResponseHeaders(500, -1)
            exchange.close()
        })
        val client =
            BinanceUsdmUserDataClient(baseUrl!!, java.time.Duration.ofSeconds(2), java.time.Clock.systemUTC(), limiter)
        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable {
            client.requestArchive(
                "TRADE", 1, 2, BinanceUsdmUserDataClient.Credentials("key", "secret"),
                java.lang.Runnable { quotaReservations.incrementAndGet() })
        }).isInstanceOf(wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException::class.java)
        org.assertj.core.api.Assertions.assertThat(requests.get()).isZero()
        org.assertj.core.api.Assertions.assertThat(quotaReservations.get()).isZero()
    }

    @org.junit.jupiter.api.Test
    fun forwardsErrorResponseHeadersBeforeDefaultErrorMapping() {
        val limiter: wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter =
            org.mockito.Mockito.mock<wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter>(wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter::class.java)
        org.mockito.kotlin.whenever(limiter.requestLease())
            .thenReturn(java.time.Duration.ofSeconds(60))
        val permit = wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter.Permit(
            "fixture", "/fapi/v1/trade/asyn",
            wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter.Rule(
                "fapi",
                1000,
                2160,
                java.time.Duration.ofMinutes(1),
                "X-MBX-USED-WEIGHT-1M"
            )
        )
        org.mockito.kotlin.whenever(
            limiter.reserve(
                "/fapi/v1/trade/asyn"
            )
        ).thenReturn(permit)
        org.mockito.Mockito.doThrow(
            wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException(
                "BINANCE_RATE_LIMIT_WAIT",
                Instant.now().plusSeconds(17)
            )
        )
            .`when`<wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter?>(limiter)
            .observe(permit, 429, "2400", "17")
        server!!.createContext("/fapi/v1/trade/asyn", { exchange ->
            exchange.getResponseHeaders().add("X-MBX-USED-WEIGHT-1M", "2400")
            exchange.getResponseHeaders().add("Retry-After", "17")
            exchange.sendResponseHeaders(429, -1)
            exchange.close()
        })
        val client =
            BinanceUsdmUserDataClient(baseUrl!!, java.time.Duration.ofSeconds(2), java.time.Clock.systemUTC(), limiter)
        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable {
            client.requestArchive(
                "TRADE",
                1,
                2,
                BinanceUsdmUserDataClient.Credentials("key", "secret")
            )
        })
            .isInstanceOf(wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException::class.java)
        org.mockito.Mockito.verify<wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter>(limiter)
            .observe(permit, 429, "2400", "17")
    }

    @org.junit.jupiter.api.Test
    fun readsTheSameAccountAliasFromEveryBalanceAsset() {
        server!!.createContext("/fapi/v3/balance", { exchange ->
            val body: ByteArray = ("[{\"asset\":\"USDT\",\"accountAlias\":\"SgsR\"},"
                    + "{\"asset\":\"USDC\",\"accountAlias\":\"SgsR\"}]")
                .toByteArray(java.nio.charset.StandardCharsets.UTF_8)
            exchange.getResponseHeaders().add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.getResponseBody().write(body)
            exchange.close()
        })

        org.assertj.core.api.Assertions.assertThat(
            client().accountAlias(
                BinanceUsdmUserDataClient.Credentials(
                    "key",
                    "secret"
                )
            )
        ).isEqualTo("SgsR")
    }

    @org.junit.jupiter.api.Test
    fun rejectsMissingAccountAliasInsteadOfAllowingUnidentifiedRegistration() {
        server!!.createContext("/fapi/v3/balance", { exchange ->
            val body: ByteArray = "[{\"asset\":\"USDT\"}]".toByteArray(java.nio.charset.StandardCharsets.UTF_8)
            exchange.getResponseHeaders().add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.getResponseBody().write(body)
            exchange.close()
        })

        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable {
            client().accountAlias(
                BinanceUsdmUserDataClient.Credentials("key", "secret")
            )
        })
            .isInstanceOf(BinanceJournalClientException::class.java)
            .hasMessage("BINANCE_ACCOUNT_ALIAS_MISSING")
    }

    @org.junit.jupiter.api.Test
    fun parsesTradeAndIncomeCsvWithDecimalPrecision() {
        val client = client()
        val trades: ByteArray =
            ("id,orderId,symbol,side,positionSide,price,qty,quoteQty,commission,commissionAsset,realizedPnl,time,maker\n"
                    + "1,2,BTCUSDT,BUY,BOTH,123.123456789012345678,0.1,12.312345678901234568,0.001,USDT,0,1000,true\n")
                .toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        val income: ByteArray = ("tranId,incomeType,asset,symbol,income,time\n"
                + "9,FUNDING_FEE,USDT,BTCUSDT,-0.123456789012345678,2000\n")
            .toByteArray(java.nio.charset.StandardCharsets.UTF_8)

        org.assertj.core.api.Assertions.assertThat(client.parseTradeArchive(trades).first().price!!.toPlainString())
            .isEqualTo("123.123456789012345678")
        org.assertj.core.api.Assertions.assertThat(client.parseIncomeArchive(income).first().amount!!.toPlainString())
            .isEqualTo("-0.123456789012345678")
    }

    @org.junit.jupiter.api.Test
    fun parsesHumanReadableTradeArchiveHeadersReturnedByBinance() {
        val client = client()
        val trades: ByteArray = (("\uFEFFUid,Time(UTC),Symbol,Side,Position Side,Price,Quantity,Amount,Fee,"
                + "Realized Profit,Buyer,Maker,Trade Id,Order Id\n"
                + "1,2025-01-02 03:04:05,BTCUSDT,BUY,BOTH,100.5,0.2,20.1,0.01 USDT,0E-8,true,false,9,10\n"))
            .toByteArray(java.nio.charset.StandardCharsets.UTF_8)

        val fill: ImportedFill = client.parseTradeArchive(trades).first()

        org.assertj.core.api.Assertions.assertThat(fill.tradeId).isEqualTo(9)
        org.assertj.core.api.Assertions.assertThat(fill.orderId).isEqualTo(10)
        org.assertj.core.api.Assertions.assertThat(fill.quoteQuantity).isEqualByComparingTo("20.1")
        org.assertj.core.api.Assertions.assertThat(fill.commission).isEqualByComparingTo("0.01")
        org.assertj.core.api.Assertions.assertThat(fill.commissionAsset).isEqualTo("USDT")
        org.assertj.core.api.Assertions.assertThat(fill.executedAtEpochMs)
            .isEqualTo(Instant.parse("2025-01-02T03:04:05Z").toEpochMilli())
    }

    @org.junit.jupiter.api.Test
    fun parsesHumanReadableIncomeArchiveHeadersReturnedByBinance() {
        val client = client()
        val income: ByteArray = ("\uFEFFDate(UTC),type,Amount,Asset,Symbol,Transaction ID\n"
                + "2025-01-02 03:04:05,FUNDING_FEE,-0.25,USDT,BTCUSDT,11\n")
            .toByteArray(java.nio.charset.StandardCharsets.UTF_8)

        val event: ImportedLedgerEvent = client.parseIncomeArchive(income).first()

        org.assertj.core.api.Assertions.assertThat(event.transactionId).isEqualTo(11)
        org.assertj.core.api.Assertions.assertThat(event.incomeType).isEqualTo("FUNDING_FEE")
        org.assertj.core.api.Assertions.assertThat(event.amount).isEqualByComparingTo("-0.25")
        org.assertj.core.api.Assertions.assertThat(event.occurredAtEpochMs)
            .isEqualTo(Instant.parse("2025-01-02T03:04:05Z").toEpochMilli())
    }

    @org.junit.jupiter.api.Test
    @kotlin.Throws(java.lang.Exception::class)
    fun acceptsValidHeaderOnlyArchivesAsEmptyPeriods() {
        val client = client()
        val trades: ByteArray = ("Uid,Time(UTC),Symbol,Side,Position Side,Price,Quantity,Amount,Fee,"
                + "Realized Profit,Buyer,Maker,Trade Id,Order Id\n").toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        val income: ByteArray = "Date(UTC),type,Amount,Asset,Symbol,Transaction ID\n"
            .toByteArray(java.nio.charset.StandardCharsets.UTF_8)

        org.assertj.core.api.Assertions.assertThat<ImportedFill?>(client.parseTradeArchive(trades)).isEmpty()
        org.assertj.core.api.Assertions.assertThat<ImportedLedgerEvent?>(client.parseIncomeArchive(income)).isEmpty()
        org.assertj.core.api.Assertions.assertThat<ImportedFill?>(client.parseTradeArchive(zip(trades)!!)).isEmpty()
        org.assertj.core.api.Assertions.assertThat<ImportedLedgerEvent?>(client.parseIncomeArchive(zip(income)!!))
            .isEmpty()
        val apiTrades: ByteArray =
            ("id,orderId,symbol,side,price,qty,quoteQty,commission,commissionAsset,realizedPnl,time")
                .toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        val apiIncome: ByteArray = "\uFEFFtranId,incomeType,asset,income,time\r\n\r\n"
            .toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        org.assertj.core.api.Assertions.assertThat<ImportedFill?>(client.parseTradeArchive(apiTrades)).isEmpty()
        org.assertj.core.api.Assertions.assertThat<ImportedLedgerEvent?>(client.parseIncomeArchive(apiIncome)).isEmpty()
        org.assertj.core.api.Assertions.assertThat<ImportedFill?>(client.parseTradeArchive(zip(apiTrades)!!)).isEmpty()
        org.assertj.core.api.Assertions.assertThat<ImportedLedgerEvent?>(client.parseIncomeArchive(zip(apiIncome)!!))
            .isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["", "\n", "\r\n", "  ", "No data", "<html>Error</html>", "time,symbol\n", "Date(UTC),type\n", "PK"]
    )
    @kotlin.Throws(java.lang.Exception::class)
    fun rejectsMissingOrMalformedArchiveHeadersInsteadOfTreatingThemAsEmpty(content: kotlin.String) {
        val client = client()
        val archive: ByteArray = content.toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable { client.parseTradeArchive(archive) })
            .isInstanceOf(BinanceJournalClientException::class.java)
            .hasMessage("BINANCE_ARCHIVE_INVALID")
        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable { client.parseIncomeArchive(archive) })
            .isInstanceOf(BinanceJournalClientException::class.java)
            .hasMessage("BINANCE_ARCHIVE_INVALID")
        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable { client.parseTradeArchive(zip(archive)!!) })
            .isInstanceOf(BinanceJournalClientException::class.java)
            .hasMessage("BINANCE_ARCHIVE_INVALID")
        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable { client.parseIncomeArchive(zip(archive)!!) })
            .isInstanceOf(BinanceJournalClientException::class.java)
            .hasMessage("BINANCE_ARCHIVE_INVALID")
    }

    @org.junit.jupiter.api.Test
    fun acceptsOnlyKnownHttpsArchiveHostsOrTheConfiguredBaseHost() {
        val client = client()

        org.assertj.core.api.Assertions.assertThat(
            client.isTrustedArchiveUri(
                java.net.URI.create(
                    "https://d11ggcthlh2gdm.cloudfront.net/archive.csv?token=signed"
                )
            )
        ).isTrue()
        org.assertj.core.api.Assertions.assertThat(client.isTrustedArchiveUri(java.net.URI.create("https://download.binance.com/archive.csv")))
            .isTrue()
        org.assertj.core.api.Assertions.assertThat(client.isTrustedArchiveUri(java.net.URI.create("https://evil.example/archive.csv")))
            .isFalse()
        org.assertj.core.api.Assertions.assertThat(client.isTrustedArchiveUri(java.net.URI.create("http://d11ggcthlh2gdm.cloudfront.net/archive.csv")))
            .isFalse()
    }

    @org.junit.jupiter.api.Test
    fun discoversSymbolsAndReadsIndividualTradeIdsFromRecentRestHistory() {
        server!!.createContext("/fapi/v1/allOrders", { exchange ->
            respond(
                exchange,
                "[{\"symbol\":\"ARBUSDT\",\"executedQty\":\"1.5\"},"
                        + "{\"symbol\":\"BTCUSDT\",\"executedQty\":\"0\"}]"
            )
        })
        server!!.createContext("/fapi/v1/userTrades", { exchange ->
            respond(
                exchange,
                ("[{\"id\":42,\"orderId\":99,\"symbol\":\"ARBUSDT\",\"side\":\"BUY\","
                        + "\"positionSide\":\"SHORT\",\"price\":\"1.25\",\"qty\":\"1.5\","
                        + "\"quoteQty\":\"1.875\",\"commission\":\"0.01\","
                        + "\"commissionAsset\":\"USDT\",\"realizedPnl\":\"-0.2\","
                        + "\"time\":1000,\"maker\":false}]")
            )
        })
        val credentials = BinanceUsdmUserDataClient.Credentials("key", "secret")
        val range = BinanceUsdmUserDataClient.InstantRange(Instant.ofEpochMilli(1000), Instant.ofEpochMilli(2000))

        org.assertj.core.api.Assertions.assertThat<kotlin.String?>(client().tradedSymbols(range, credentials))
            .containsExactly("ARBUSDT")
        val fills: kotlin.collections.MutableList<ImportedFill>? = client().trades("ARBUSDT", range, credentials)
        org.assertj.core.api.Assertions.assertThat<ImportedFill?>(fills).hasSize(1)
        org.assertj.core.api.Assertions.assertThat(fills!!.first().tradeId).isEqualTo(42)
        org.assertj.core.api.Assertions.assertThat(fills.first().positionSide).isEqualTo("SHORT")
    }

    @org.junit.jupiter.api.Test
    fun splitsAFullTradePageInsteadOfSilentlyLosingOlderRows() {
        val requests: AtomicInteger = AtomicInteger()
        val fullPage = "[" + "{\"id\":1},".repeat(999) + "{\"id\":1}]"
        server!!.createContext("/fapi/v1/userTrades", { exchange ->
            requests.incrementAndGet()
            val query: kotlin.String = exchange.getRequestURI().getRawQuery()
            respond(exchange, if (query.contains("endTime=1000")) fullPage else "[]")
        })
        val range = BinanceUsdmUserDataClient.InstantRange(Instant.ofEpochMilli(1000), Instant.ofEpochMilli(1000))

        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable {
            client().trades(
                "ARBUSDT",
                range,
                BinanceUsdmUserDataClient.Credentials("key", "secret")
            )
        })
            .isInstanceOf(BinanceJournalClientException::class.java)
            .hasMessage("BINANCE_RECENT_HISTORY_PAGE_OVERFLOW")
        org.assertj.core.api.Assertions.assertThat(requests.get()).isEqualTo(1)
    }

    @org.junit.jupiter.api.Test
    fun readsBothHalvesWhenATradePageIsFull() {
        val requests: AtomicInteger = AtomicInteger()
        val fullPage = "[" + "{\"id\":1},".repeat(999) + "{\"id\":1}]"
        server!!.createContext("/fapi/v1/userTrades", { exchange ->
            requests.incrementAndGet()
            val query: kotlin.String = exchange.getRequestURI().getRawQuery()
            if (query.contains("startTime=1000") && query.contains("endTime=2000")) {
                respond(exchange, fullPage)
                return@createContext
            }
            val id = (if (query.contains("endTime=1500")) 1 else 2).toLong()
            respond(
                exchange, ("[{\"id\":" + id + ",\"orderId\":9,\"symbol\":\"ARBUSDT\","
                        + "\"side\":\"BUY\",\"positionSide\":\"SHORT\",\"price\":\"1\","
                        + "\"qty\":\"1\",\"quoteQty\":\"1\",\"commission\":\"0\","
                        + "\"commissionAsset\":\"USDT\",\"realizedPnl\":\"0\","
                        + "\"time\":1000,\"maker\":false}]")
            )
        })

        val fills: kotlin.collections.MutableList<ImportedFill>? = client().trades(
            "ARBUSDT", BinanceUsdmUserDataClient.InstantRange(
                Instant.ofEpochMilli(1000), Instant.ofEpochMilli(2000)
            ), BinanceUsdmUserDataClient.Credentials("key", "secret")
        )

        org.assertj.core.api.Assertions.assertThat<ImportedFill?>(fills)
            .extracting<Long?, java.lang.RuntimeException?>(ThrowingExtractor { fill: ImportedFill -> fill.tradeId })
            .containsExactly(1L, 2L)
        org.assertj.core.api.Assertions.assertThat(requests.get()).isEqualTo(3)
    }

    @org.junit.jupiter.api.Test
    fun readsTheNextIncomePageWhenTheFirstPageIsFull() {
        val requests: AtomicInteger = AtomicInteger()
        val row = ("{\"tranId\":1,\"incomeType\":\"FUNDING_FEE\",\"asset\":\"USDT\","
                + "\"symbol\":\"ARBUSDT\",\"income\":\"-0.01\",\"time\":1000}")
        server!!.createContext("/fapi/v1/income", { exchange ->
            requests.incrementAndGet()
            respond(
                exchange, if (exchange.getRequestURI().getRawQuery().contains("page=1"))
                    "[" + (row + ",").repeat(999) + row + "]"
                else
                    ("[{\"tranId\":2,\"incomeType\":\"FUNDING_FEE\",\"asset\":\"USDT\","
                            + "\"symbol\":\"ARBUSDT\",\"income\":\"-0.02\",\"time\":2000}]")
            )
        })

        val events: kotlin.collections.MutableList<ImportedLedgerEvent>? = client().income(
            BinanceUsdmUserDataClient.InstantRange(
                Instant.ofEpochMilli(1000), Instant.ofEpochMilli(2000)
            ), BinanceUsdmUserDataClient.Credentials("key", "secret")
        )

        org.assertj.core.api.Assertions.assertThat<ImportedLedgerEvent?>(events).hasSize(1001)
        org.assertj.core.api.Assertions.assertThat(events!!.last().transactionId).isEqualTo(2)
        org.assertj.core.api.Assertions.assertThat(requests.get()).isEqualTo(2)
    }

    @kotlin.Throws(IOException::class)
    private fun respond(exchange: com.sun.net.httpserver.HttpExchange, json: kotlin.String) {
        val body: ByteArray = json.toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        exchange.getResponseHeaders().add("Content-Type", "application/json")
        exchange.sendResponseHeaders(200, body.size.toLong())
        exchange.getResponseBody().write(body)
        exchange.close()
    }

    @kotlin.Throws(IOException::class)
    private fun zip(csv: ByteArray?): ByteArray? {
        val output = java.io.ByteArrayOutputStream()
        ZipOutputStream(output).use { archive ->
            archive.putNextEntry(ZipEntry("archive.csv"))
            archive.write(csv)
            archive.closeEntry()
        }
        return output.toByteArray()
    }

    private fun client(): BinanceUsdmUserDataClient {
        return BinanceUsdmUserDataClient(
            baseUrl!!, java.time.Duration.ofSeconds(2), java.time.Clock.fixed(Instant.ofEpochMilli(1000), ZoneOffset.UTC)
        )
    }
}
