package wcwdfu.weasel.binance.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;

class BinanceRequestWeightLimiterTest {

    @Test
    void unknownRouteAndInvalidSettingsAreRejected() {
        var redis = mock(StringRedisTemplate.class);
        var limiter = new BinanceRequestWeightLimiter(redis, "test", 2160, 5400, Duration.ofSeconds(60));
        assertThat(limiter.rule("/fapi/v1/trade/asyn").weight()).isEqualTo(1000);
        assertThat(limiter.rule("/fapi/v1/trade/asyn/id").weight()).isEqualTo(10);
        assertThat(limiter.rule("/fapi/v1/income").weight()).isEqualTo(30);
        assertThatThrownBy(() -> limiter.reserve("/fapi/unknown")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BinanceRequestWeightLimiter(redis, "bad{group}", 2160, 5400,
            Duration.ofSeconds(60))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new BinanceRequestWeightLimiter(redis, "test", 2401, 5400,
            Duration.ofSeconds(60))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void redisFailureHasNoUncoordinatedFallbackAndResponseFailureIsUncertain() {
        var redis = mock(StringRedisTemplate.class);
        when(redis.execute(any(org.springframework.data.redis.core.script.RedisScript.class), any(java.util.List.class),
            any(Object[].class))).thenThrow(new RedisConnectionFailureException("fixture"));
        var limiter = new BinanceRequestWeightLimiter(redis, "test", 2160, 5400, Duration.ofSeconds(60));
        assertThatThrownBy(() -> limiter.reserve("/fapi/v3/account"))
            .isInstanceOfSatisfying(BinanceRateLimitException.class, exception -> {
                assertThat(exception.getCode()).isEqualTo("BINANCE_RATE_LIMIT_COORDINATOR_UNAVAILABLE");
                assertThat(exception.isDefinitelyNotExecuted()).isTrue();
            });
        var permit = new BinanceRequestWeightLimiter.Permit("fixture", "/fapi/v3/account",
            limiter.rule("/fapi/v3/account"));
        assertThatThrownBy(() -> limiter.observe(permit, 200, "5", null))
            .isInstanceOfSatisfying(BinanceRateLimitException.class, exception ->
                assertThat(exception.isDefinitelyNotExecuted()).isFalse());
    }
}
