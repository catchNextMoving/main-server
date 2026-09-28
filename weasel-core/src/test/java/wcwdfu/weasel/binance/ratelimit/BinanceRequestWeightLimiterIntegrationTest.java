package wcwdfu.weasel.binance.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.CountDownLatch;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

@Tag("medium")
class BinanceRequestWeightLimiterIntegrationTest {

    private LettuceConnectionFactory factory;
    private StringRedisTemplate redis;
    private String group;
    private BinanceRequestWeightLimiter first;
    private BinanceRequestWeightLimiter second;

    @BeforeEach
    void connect() {
        factory = new LettuceConnectionFactory(System.getenv().getOrDefault("TEST_REDIS_HOST", "127.0.0.1"),
            Integer.parseInt(System.getenv().getOrDefault("TEST_REDIS_PORT", "6380")));
        factory.afterPropertiesSet();
        factory.start();
        redis = new StringRedisTemplate(factory);
        group = "test-" + UUID.randomUUID();
        first = limiter(group);
        second = limiter(group);
    }

    @AfterEach
    void close() {
        deleteFixture(group);
        factory.destroy();
    }

    private void deleteFixture(String scope) {
        // Only keys belonging to this randomly-named fixture, never FLUSHDB.
        var keys = redis.keys("weasel:binance:{" + scope + "}:*");
        if (keys != null && !keys.isEmpty()) redis.delete(keys);
    }

    private BinanceRequestWeightLimiter limiter(String scope) {
        return new BinanceRequestWeightLimiter(redis, scope, 2160, 5400, Duration.ofSeconds(60));
    }

    @Test
    void twoInstancesCannotReserveAThirdThousandWeightRequest() {
        first.reserve("/fapi/v1/trade/asyn");
        second.reserve("/fapi/v1/income/asyn");
        assertThatThrownBy(() -> first.reserve("/fapi/v1/trade/asyn"))
            .isInstanceOf(BinanceRateLimitException.class);
        try {
            assertThat(limiter(group + "-other").reserve("/fapi/v1/trade/asyn")).isNotNull();
        } finally {
            deleteFixture(group + "-other");
        }
    }

    @Test
    void simultaneousReservationsAreAtomicAcrossInstances() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(12)) {
            List<Future<Boolean>> requests = new ArrayList<>();
            for (int index = 0; index < 12; index++) {
                var limiter = index % 2 == 0 ? first : second;
                requests.add(workers.submit(() -> {
                    start.await();
                    try {
                        limiter.reserve("/fapi/v1/trade/asyn");
                        return true;
                    } catch (BinanceRateLimitException exception) {
                        return false;
                    }
                }));
            }
            start.countDown();
            int admitted = 0;
            for (var request : requests) if (request.get()) admitted++;
            assertThat(admitted).isEqualTo(2);
        }
    }

    @Test
    void headersIncludeOtherInFlightRequestsAndLateResponsesCannotReduceUsage() {
        var cheap = first.reserve("/fapi/v3/account");
        var expensive = second.reserve("/fapi/v1/trade/asyn");
        first.observe(cheap, 200, "1210", null);
        second.observe(expensive, 200, "1100", null);
        assertThatThrownBy(() -> first.reserve("/fapi/v3/account"))
            .isInstanceOf(BinanceRateLimitException.class);
    }

    @Test
    void absentOrMalformedHeadersNeverRefundChargedRequests() {
        first.observe(first.reserve("/fapi/v1/trade/asyn"), 200, null, null);
        second.observe(second.reserve("/fapi/v1/income/asyn"), 500, "invalid", null);
        assertThatThrownBy(() -> first.reserve("/fapi/v1/trade/asyn"))
            .isInstanceOf(BinanceRateLimitException.class);
    }

    @Test
    void onlyKnownUnsentReservationCanBeCancelledAndHeaderFloorRemainsSafe() {
        var cheap = first.reserve("/fapi/v3/account");
        var unsent = second.reserve("/fapi/v1/trade/asyn");
        first.observe(cheap, 200, "1200", null);
        second.cancelUnsent(unsent);
        assertThat(first.reserve("/fapi/v3/account")).isNotNull();
        assertThatThrownBy(() -> first.reserve("/fapi/v1/trade/asyn"))
            .isInstanceOf(BinanceRateLimitException.class); // Still respects external usage 1200.
    }

    @Test
    void rollingWindowReleasesCompletedRequestsWithoutAnotherProbe() {
        var rule = new BinanceRequestWeightLimiter.Rule("short", 1000, 1000, Duration.ofMillis(120), "weight");
        first.observe(first.reserve("fixture", rule), 200, "1000", null);
        assertThatThrownBy(() -> second.reserve("fixture", rule)).isInstanceOf(BinanceRateLimitException.class);
        await().ignoreException(BinanceRateLimitException.class).pollInterval(Duration.ofMillis(20)).atMost(Duration.ofSeconds(2))
            .untilAsserted(() -> assertThat(second.reserve("fixture", rule)).isNotNull());
    }

    @Test
    void throttleResponsePausesOtherEndpointsAndOtherInstances() {
        var request = first.reserve("/fapi/v3/account");
        assertThatThrownBy(() -> first.observe(request, 429, "5", "1"))
            .isInstanceOfSatisfying(BinanceRateLimitException.class,
                exception -> assertThat(exception.isDefinitelyNotExecuted()).isTrue());
        assertThatThrownBy(() -> second.reserve("/sapi/v1/account/apiRestrictions"))
            .isInstanceOf(BinanceRateLimitException.class);
        await().ignoreException(BinanceRateLimitException.class).pollInterval(Duration.ofMillis(50)).atMost(Duration.ofSeconds(3))
            .untilAsserted(() -> assertThat(second.reserve("/sapi/v1/account/apiRestrictions")).isNotNull());
    }

    @Test
    void missingBanExpiryUsesMaximumBanNotOptimisticRetry() {
        Instant before = Instant.now();
        assertThatThrownBy(() -> first.observe(first.reserve("/fapi/v3/account"), 418, null, null))
            .isInstanceOfSatisfying(BinanceRateLimitException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo("BINANCE_IP_BANNED");
                assertThat(exception.getRetryAt()).isAfter(before.plus(Duration.ofDays(3)).minusSeconds(1));
            });
        assertThatThrownBy(() -> second.reserve("/fapi/v1/income/asyn"))
            .isInstanceOf(BinanceRateLimitException.class);
    }

    @Test
    void differingInstancePoliciesFailClosedRatherThanBypassingBudget() {
        first.reserve("/fapi/v3/account");
        var inconsistent = new BinanceRequestWeightLimiter(redis, group, 2400, 5400, Duration.ofSeconds(60));
        assertThatThrownBy(() -> inconsistent.reserve("/fapi/v3/account"))
            .isInstanceOfSatisfying(BinanceRateLimitException.class, exception ->
                assertThat(exception.getCode()).isEqualTo("BINANCE_RATE_LIMIT_COORDINATOR_UNAVAILABLE"));
    }

    @Test
    void walletBucketsAreSeparateAndWithdrawalUidBudgetIsConservative() {
        first.reserve("/fapi/v1/trade/asyn");
        first.reserve("/fapi/v1/income/asyn");
        assertThat(second.reserve("/sapi/v1/account/apiRestrictions")).isNotNull();
        assertThat(second.reserve("/sapi/v1/capital/deposit/hisrec")).isNotNull();
        for (int index = 0; index < 9; index++) first.reserve("/sapi/v1/capital/withdraw/history");
        assertThatThrownBy(() -> second.reserve("/sapi/v1/capital/withdraw/history"))
            .isInstanceOf(BinanceRateLimitException.class);
    }
}
