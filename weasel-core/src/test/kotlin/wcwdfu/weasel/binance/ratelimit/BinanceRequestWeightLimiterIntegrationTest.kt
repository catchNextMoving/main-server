package wcwdfu.weasel.binance.ratelimit

import java.util.ArrayList
import java.util.UUID

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.awaitility.Awaitility
import org.awaitility.core.ThrowingRunnable
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import java.time.Duration
import java.time.Instant
import java.util.*
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.function.Consumer

@Tag("medium")
class BinanceRequestWeightLimiterIntegrationTest {
    private var factory: LettuceConnectionFactory? = null
    private var redis: StringRedisTemplate? = null
    private var group: String? = null
    private var first: BinanceRequestWeightLimiter? = null
    private var second: BinanceRequestWeightLimiter? = null

    @BeforeEach
    fun connect() {
        factory = LettuceConnectionFactory(
            System.getenv().getOrDefault("TEST_REDIS_HOST", "127.0.0.1"),
            System.getenv().getOrDefault("TEST_REDIS_PORT", "6380").toInt()
        )
        factory!!.afterPropertiesSet()
        factory!!.start()
        redis = StringRedisTemplate(factory!!)
        group = "test-" + UUID.randomUUID()
        first = limiter(group)
        second = limiter(group)
    }

    @AfterEach
    fun close() {
        deleteFixture(group)
        factory!!.destroy()
    }

    private fun deleteFixture(scope: String?) {
        // Only keys belonging to this randomly-named fixture, never FLUSHDB.
        val keys = redis!!.keys("weasel:binance:{" + scope + "}:*")
        if (keys != null && !keys.isEmpty()) redis!!.delete(keys)
    }

    private fun limiter(scope: String?): BinanceRequestWeightLimiter {
        return BinanceRequestWeightLimiter(redis!!, scope!!, 2160, 5400, Duration.ofSeconds(60))
    }

    @Test
    fun twoInstancesCannotReserveAThirdThousandWeightRequest() {
        first!!.reserve("/fapi/v1/trade/asyn")
        second!!.reserve("/fapi/v1/income/asyn")
        Assertions.assertThatThrownBy(ThrowingCallable { first!!.reserve("/fapi/v1/trade/asyn") })
            .isInstanceOf(BinanceRateLimitException::class.java)
        try {
            Assertions.assertThat<BinanceRequestWeightLimiter.Permit?>(limiter(group + "-other").reserve("/fapi/v1/trade/asyn"))
                .isNotNull()
        } finally {
            deleteFixture(group + "-other")
        }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun simultaneousReservationsAreAtomicAcrossInstances() {
        val start = CountDownLatch(1)
        Executors.newFixedThreadPool(12).use { workers ->
            val requests: MutableList<Future<Boolean>> = ArrayList<Future<Boolean>>()
            for (index in 0..11) {
                val limiter = (if (index % 2 == 0) first else second)!!
                requests.add(workers.submit<Boolean?>(Callable {
                    start.await()
                    try {
                        limiter.reserve("/fapi/v1/trade/asyn")
                        return@Callable true
                    } catch (exception: BinanceRateLimitException) {
                        return@Callable false
                    }
                }))
            }
            start.countDown()
            var admitted = 0
            for (request in requests) if (request.get()) admitted++
            Assertions.assertThat(admitted).isEqualTo(2)
        }
    }

    @Test
    fun headersIncludeOtherInFlightRequestsAndLateResponsesCannotReduceUsage() {
        val cheap = first!!.reserve("/fapi/v3/account")
        val expensive = second!!.reserve("/fapi/v1/trade/asyn")
        first!!.observe(cheap, 200, "1210", null)
        second!!.observe(expensive, 200, "1100", null)
        Assertions.assertThatThrownBy(ThrowingCallable { first!!.reserve("/fapi/v3/account") })
            .isInstanceOf(BinanceRateLimitException::class.java)
    }

    @Test
    fun absentOrMalformedHeadersNeverRefundChargedRequests() {
        first!!.observe(first!!.reserve("/fapi/v1/trade/asyn"), 200, null, null)
        second!!.observe(second!!.reserve("/fapi/v1/income/asyn"), 500, "invalid", null)
        Assertions.assertThatThrownBy(ThrowingCallable { first!!.reserve("/fapi/v1/trade/asyn") })
            .isInstanceOf(BinanceRateLimitException::class.java)
    }

    @Test
    fun onlyKnownUnsentReservationCanBeCancelledAndHeaderFloorRemainsSafe() {
        val cheap = first!!.reserve("/fapi/v3/account")
        val unsent = second!!.reserve("/fapi/v1/trade/asyn")
        first!!.observe(cheap, 200, "1200", null)
        second!!.cancelUnsent(unsent)
        Assertions.assertThat<BinanceRequestWeightLimiter.Permit?>(first!!.reserve("/fapi/v3/account")).isNotNull()
        Assertions.assertThatThrownBy(ThrowingCallable { first!!.reserve("/fapi/v1/trade/asyn") })
            .isInstanceOf(BinanceRateLimitException::class.java) // Still respects external usage 1200.
    }

    @Test
    fun rollingWindowReleasesCompletedRequestsWithoutAnotherProbe() {
        val rule = BinanceRequestWeightLimiter.Rule("short", 1000, 1000, Duration.ofMillis(120), "weight")
        first!!.observe(first!!.reserve("fixture", rule), 200, "1000", null)
        Assertions.assertThatThrownBy(ThrowingCallable { second!!.reserve("fixture", rule) }).isInstanceOf(
            BinanceRateLimitException::class.java
        )
        Awaitility.await().ignoreException(BinanceRateLimitException::class.java).pollInterval(Duration.ofMillis(20))
            .atMost(
                Duration.ofSeconds(2)
            )
            .untilAsserted(ThrowingRunnable {
                Assertions.assertThat<BinanceRequestWeightLimiter.Permit?>(
                    second!!.reserve(
                        "fixture",
                        rule
                    )
                ).isNotNull()
            })
    }

    @Test
    fun throttleResponsePausesOtherEndpointsAndOtherInstances() {
        val request = first!!.reserve("/fapi/v3/account")
        Assertions.assertThatThrownBy(ThrowingCallable { first!!.observe(request, 429, "5", "1") })
            .isInstanceOfSatisfying<BinanceRateLimitException?>(
                BinanceRateLimitException::class.java,
                Consumer { exception: BinanceRateLimitException ->
                    Assertions.assertThat(exception.isDefinitelyNotExecuted).isTrue()
                })
        Assertions.assertThatThrownBy(ThrowingCallable { second!!.reserve("/sapi/v1/account/apiRestrictions") })
            .isInstanceOf(BinanceRateLimitException::class.java)
        Awaitility.await().ignoreException(BinanceRateLimitException::class.java).pollInterval(Duration.ofMillis(50))
            .atMost(
                Duration.ofSeconds(3)
            )
            .untilAsserted(ThrowingRunnable {
                Assertions.assertThat<BinanceRequestWeightLimiter.Permit?>(
                    second!!.reserve(
                        "/sapi/v1/account/apiRestrictions"
                    )
                ).isNotNull()
            })
    }

    @Test
    fun missingBanExpiryUsesMaximumBanNotOptimisticRetry() {
        val before = Instant.now()
        Assertions.assertThatThrownBy(ThrowingCallable {
            first!!.observe(
                first!!.reserve("/fapi/v3/account"),
                418,
                null,
                null
            )
        })
            .isInstanceOfSatisfying<BinanceRateLimitException?>(
                BinanceRateLimitException::class.java,
                Consumer { exception: BinanceRateLimitException ->
                    Assertions.assertThat(exception.code).isEqualTo("BINANCE_IP_BANNED")
                    Assertions.assertThat(exception.retryAt)
                        .isAfter(before.plus(Duration.ofDays(3)).minusSeconds(1))
                })
        Assertions.assertThatThrownBy(ThrowingCallable { second!!.reserve("/fapi/v1/income/asyn") })
            .isInstanceOf(BinanceRateLimitException::class.java)
    }

    @Test
    fun differingInstancePoliciesFailClosedRatherThanBypassingBudget() {
        first!!.reserve("/fapi/v3/account")
        val inconsistent = BinanceRequestWeightLimiter(redis!!, group!!, 2400, 5400, Duration.ofSeconds(60))
        Assertions.assertThatThrownBy(ThrowingCallable { inconsistent.reserve("/fapi/v3/account") })
            .isInstanceOfSatisfying<BinanceRateLimitException?>(
                BinanceRateLimitException::class.java,
                Consumer { exception: BinanceRateLimitException ->
                    Assertions.assertThat(exception.code).isEqualTo("BINANCE_RATE_LIMIT_COORDINATOR_UNAVAILABLE")
                })
    }

    @Test
    fun walletBucketsAreSeparateAndWithdrawalUidBudgetIsConservative() {
        first!!.reserve("/fapi/v1/trade/asyn")
        first!!.reserve("/fapi/v1/income/asyn")
        Assertions.assertThat<BinanceRequestWeightLimiter.Permit?>(second!!.reserve("/sapi/v1/account/apiRestrictions"))
            .isNotNull()
        Assertions.assertThat<BinanceRequestWeightLimiter.Permit?>(second!!.reserve("/sapi/v1/capital/deposit/hisrec"))
            .isNotNull()
        for (index in 0..8) first!!.reserve("/sapi/v1/capital/withdraw/history")
        Assertions.assertThatThrownBy(ThrowingCallable { second!!.reserve("/sapi/v1/capital/withdraw/history") })
            .isInstanceOf(BinanceRateLimitException::class.java)
    }
}
