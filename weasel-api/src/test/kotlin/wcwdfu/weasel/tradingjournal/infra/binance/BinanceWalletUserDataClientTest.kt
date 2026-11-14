package wcwdfu.weasel.tradingjournal.infra.binance

import java.io.IOException
import org.assertj.core.api.iterable.ThrowingExtractor
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.ImportedWalletTransaction
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.ArrayList
import java.util.concurrent.atomic.AtomicReference
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import wcwdfu.weasel.tradingjournal.infra.binance.BinanceUsdmUserDataClient.Credentials

import com.sun.net.httpserver.HttpServer

class BinanceWalletUserDataClientTest {
    @org.junit.jupiter.api.Test
    fun rateLimitAdmissionIsNotMisclassifiedAsUnsafeOrInvalidPermissions() {
        val limiter: wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter =
            org.mockito.Mockito.mock<wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter>(wcwdfu.weasel.binance.ratelimit.BinanceRequestWeightLimiter::class.java)
        org.mockito.kotlin.whenever(limiter.requestLease())
            .thenReturn(java.time.Duration.ofSeconds(60))
        org.mockito.kotlin.whenever(
            limiter.reserve(
                "/sapi/v1/account/apiRestrictions"
            )
        )
            .thenThrow(
                wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException(
                    "BINANCE_RATE_LIMIT_WAIT", Instant.now().plusSeconds(60)
                )
            )
        val client =
            BinanceWalletUserDataClient(baseUrl!!, java.time.Duration.ofSeconds(2), java.time.Clock.systemUTC(), limiter)
        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable {
            client.validateReadOnlyPermission(
                BinanceUsdmUserDataClient.Credentials("key", "secret")
            )
        })
            .isInstanceOf(wcwdfu.weasel.binance.ratelimit.BinanceRateLimitException::class.java)
    }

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
    fun acceptsAReadOnlyKeyWithoutTradingOrWithdrawalPermission() {
        val queries: kotlin.collections.MutableList<kotlin.String> = java.util.ArrayList<kotlin.String>()
        server!!.createContext("/sapi/v1/account/apiRestrictions", { exchange ->
            queries.add(exchange.getRequestURI().getRawQuery())
            respond(
                exchange, "{\"enableReading\":true,\"enableFutures\":false,"
                        + "\"enableWithdrawals\":false,\"enableSpotAndMarginTrading\":false}"
            )
        })

        client().validateReadOnlyPermission(BinanceUsdmUserDataClient.Credentials("read-key", "top-secret"))

        org.assertj.core.api.Assertions.assertThat<kotlin.String?>(queries).singleElement().asString()
            .contains("recvWindow=5000", "timestamp=1000", "signature=")
            .doesNotContain("top-secret")
    }

    @org.junit.jupiter.api.Test
    fun rejectsEveryEnabledWritePermissionAndReportsItsFieldName() {
        val enabledField: AtomicReference<kotlin.String?> = AtomicReference<kotlin.String?>()
        server!!.createContext("/sapi/v1/account/apiRestrictions", { exchange ->
            val field: kotlin.String? = enabledField.get()
            val extra = if (mutableListOf<kotlin.String>(
                    "enableWithdrawals",
                    "enableSpotAndMarginTrading",
                    "enableFutures"
                ).contains(field)
            ) "" else ",\"" + field + "\":true"
            respond(
                exchange, ("{\"enableReading\":true,\"enableWithdrawals\":"
                        + ("enableWithdrawals" == field) + ",\"enableSpotAndMarginTrading\":"
                        + ("enableSpotAndMarginTrading" == field) + ",\"enableFutures\":"
                        + ("enableFutures" == field) + extra + "}")
            )
        })
        for (field in mutableListOf<kotlin.String>(
            "enableWithdrawals", "enableSpotAndMarginTrading", "enableFutures",
            "enableMargin", "enableInternalTransfer", "permitsUniversalTransfer", "enableVanillaOptions",
            "enableFixApiTrade", "enablePortfolioMarginTrading"
        )) {
            enabledField.set(field)

            org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable {
                client().validateReadOnlyPermission(
                    BinanceUsdmUserDataClient.Credentials("key", "secret")
                )
            })
                .isInstanceOfSatisfying<BinanceUnsafeApiKeyPermissionsException?>(
                    BinanceUnsafeApiKeyPermissionsException::class.java,
                    java.util.function.Consumer { exception: BinanceUnsafeApiKeyPermissionsException ->
                        org.assertj.core.api.Assertions.assertThat<kotlin.String?>(
                            exception.enabledPermissions
                        ).containsExactly(field)
                    })
        }
    }

    @org.junit.jupiter.api.Test
    fun rejectsMissingCorePermissionFieldsInsteadOfAssumingTheyAreDisabled() {
        server!!.createContext(
            "/sapi/v1/account/apiRestrictions",
            { exchange -> respond(exchange, "{\"enableReading\":true}") })

        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable {
            client().validateReadOnlyPermission(
                BinanceUsdmUserDataClient.Credentials("key", "secret")
            )
        })
            .isInstanceOfSatisfying<BinanceJournalClientException?>(
                BinanceJournalClientException::class.java,
                java.util.function.Consumer { exception: BinanceJournalClientException ->
                    org.assertj.core.api.Assertions.assertThat(
                        exception.code
                    ).isEqualTo("BINANCE_API_KEY_PERMISSIONS_INVALID")
                })
    }

    @org.junit.jupiter.api.Test
    fun rejectsMalformedWritePermissionInsteadOfTreatingItAsFalse() {
        server!!.createContext("/sapi/v1/account/apiRestrictions", { exchange ->
            respond(
                exchange,
                ("{\"enableReading\":true,\"enableWithdrawals\":false,"
                        + "\"enableSpotAndMarginTrading\":false,\"enableFutures\":false,"
                        + "\"enableInternalTransfer\":\"unknown\"}")
            )
        })

        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable {
            client().validateReadOnlyPermission(
                BinanceUsdmUserDataClient.Credentials("key", "secret")
            )
        })
            .isInstanceOfSatisfying<BinanceJournalClientException?>(
                BinanceJournalClientException::class.java,
                java.util.function.Consumer { exception: BinanceJournalClientException ->
                    org.assertj.core.api.Assertions.assertThat(
                        exception.code
                    ).isEqualTo("BINANCE_API_KEY_PERMISSIONS_INVALID")
                })
    }

    @org.junit.jupiter.api.Test
    fun paginatesDepositHistoryAndDoesNotRetainAddressFields() {
        val queries: kotlin.collections.MutableList<kotlin.String> = java.util.ArrayList<kotlin.String>()
        server!!.createContext("/sapi/v1/capital/deposit/hisrec", { exchange ->
            val query: kotlin.String = exchange.getRequestURI().getRawQuery()
            queries.add(query)
            if (query.contains("offset=0")) {
                val item = ("{\"id\":\"d1\",\"coin\":\"USDT\",\"amount\":\"1.25\","
                        + "\"status\":1,\"network\":\"TRX\",\"txId\":\"tx\","
                        + "\"address\":\"must-not-be-retained\",\"insertTime\":1000,\"completeTime\":2000}")
                respond(
                    exchange,
                    "[" + java.lang.String.join(",", java.util.Collections.nCopies<kotlin.String?>(1000, item)) + "]"
                )
            } else {
                respond(exchange, "[]")
            }
        })

        val result: kotlin.collections.MutableList<ImportedWalletTransaction>? = client().deposits(
            Instant.ofEpochMilli(10), Instant.ofEpochMilli(20), BinanceUsdmUserDataClient.Credentials("key", "secret")
        )

        org.assertj.core.api.Assertions.assertThat<ImportedWalletTransaction?>(result).hasSize(1000)
        org.assertj.core.api.Assertions.assertThat(result!!.first().recordId).isEqualTo("d1")
        org.assertj.core.api.Assertions.assertThat(result.first().statusNormalized).isEqualTo("COMPLETED")
        org.assertj.core.api.Assertions.assertThat(result.first().occurredAt).isEqualTo(Instant.ofEpochMilli(1000))
        org.assertj.core.api.Assertions.assertThat<java.lang.reflect.RecordComponent?>(result.first().javaClass.getRecordComponents())
            .extracting<kotlin.String?, java.lang.RuntimeException?>(ThrowingExtractor { it: java.lang.reflect.RecordComponent -> it.name })
            .doesNotContain("address", "addressTag")
        org.assertj.core.api.Assertions.assertThat<kotlin.String?>(queries).hasSize(2)
        org.assertj.core.api.Assertions.assertThat(queries.first()).contains(
            "startTime=10", "endTime=20", "limit=1000", "offset=0", "includeSource=false"
        )
        org.assertj.core.api.Assertions.assertThat(queries.last()).contains("offset=1000")
    }

    @org.junit.jupiter.api.Test
    fun parsesWithdrawalFeeStatusAndUtcTimestamps() {
        server!!.createContext("/sapi/v1/capital/withdraw/history", { exchange ->
            respond(
                exchange, """[{"id":"w1","coin":"BTC","amount":"0.25","transactionFee":"0.0001",
  "status":6,"network":"BTC","txId":"withdraw-tx","address":"hidden",
  "applyTime":"2026-09-20 01:02:03","completeTime":"2026-09-20 01:03:04"}]"""
            )
        })

        val result: kotlin.collections.MutableList<ImportedWalletTransaction>? = client().withdrawals(
            Instant.parse("2026-09-20T00:00:00Z"), Instant.parse("2026-09-21T00:00:00Z"),
            BinanceUsdmUserDataClient.Credentials("key", "secret")
        )

        org.assertj.core.api.Assertions.assertThat<ImportedWalletTransaction?>(result).singleElement()
            .satisfies(org.assertj.core.api.ThrowingConsumer { transaction: ImportedWalletTransaction ->
                org.assertj.core.api.Assertions.assertThat(transaction.withdrawalFee).isEqualByComparingTo("0.0001")
                org.assertj.core.api.Assertions.assertThat(transaction.statusNormalized).isEqualTo("COMPLETED")
                org.assertj.core.api.Assertions.assertThat(transaction.occurredAt)
                    .isEqualTo(Instant.parse("2026-09-20T01:02:03Z"))
                org.assertj.core.api.Assertions.assertThat(transaction.completedAt)
                    .isEqualTo(Instant.parse("2026-09-20T01:03:04Z"))
            })
    }

    private fun client(): BinanceWalletUserDataClient {
        return BinanceWalletUserDataClient(
            baseUrl!!, java.time.Duration.ofSeconds(2), java.time.Clock.fixed(Instant.ofEpochMilli(1000), ZoneOffset.UTC)
        )
    }

    @kotlin.Throws(IOException::class)
    private fun respond(exchange: com.sun.net.httpserver.HttpExchange, json: kotlin.String) {
        val body: ByteArray = json.toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        exchange.getResponseHeaders().add("Content-Type", "application/json")
        exchange.sendResponseHeaders(200, body.size.toLong())
        exchange.getResponseBody().write(body)
        exchange.close()
    }
}
