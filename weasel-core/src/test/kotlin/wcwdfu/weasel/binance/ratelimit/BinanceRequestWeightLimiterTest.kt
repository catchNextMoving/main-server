package wcwdfu.weasel.binance.ratelimit

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.RedisScript
import java.time.Duration
import java.util.function.Consumer

class BinanceRequestWeightLimiterTest {
    @Test
    fun unknownRouteAndInvalidSettingsAreRejected() {
        val redis: StringRedisTemplate? = Mockito.mock<StringRedisTemplate>(StringRedisTemplate::class.java)
        val limiter = BinanceRequestWeightLimiter(redis!!, "test", 2160, 5400, Duration.ofSeconds(60))
        Assertions.assertThat(limiter.rule("/fapi/v1/trade/asyn").weight).isEqualTo(1000)
        Assertions.assertThat(limiter.rule("/fapi/v1/trade/asyn/id").weight).isEqualTo(10)
        Assertions.assertThat(limiter.rule("/fapi/v1/income").weight).isEqualTo(30)
        Assertions.assertThatThrownBy(ThrowingCallable { limiter.reserve("/fapi/unknown") }).isInstanceOf(
            IllegalArgumentException::class.java
        )
        Assertions.assertThatThrownBy(ThrowingCallable {
            BinanceRequestWeightLimiter(
                redis, "bad{group}", 2160, 5400,
                Duration.ofSeconds(60)
            )
        }).isInstanceOf(IllegalArgumentException::class.java)
        Assertions.assertThatThrownBy(ThrowingCallable {
            BinanceRequestWeightLimiter(
                redis, "test", 2401, 5400,
                Duration.ofSeconds(60)
            )
        }).isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun redisFailureHasNoUncoordinatedFallbackAndResponseFailureIsUncertain() {
        val redis: StringRedisTemplate = Mockito.mock<StringRedisTemplate>(StringRedisTemplate::class.java)
        org.mockito.kotlin.whenever(
            redis.execute<Any>(
                org.mockito.kotlin.any<RedisScript<Any>>(), org.mockito.kotlin.any<MutableList<String>>(),
                org.mockito.kotlin.anyVararg<Any>()
            )
        ).thenThrow(RedisConnectionFailureException("fixture"))
        val limiter = BinanceRequestWeightLimiter(redis, "test", 2160, 5400, Duration.ofSeconds(60))
        Assertions.assertThatThrownBy(ThrowingCallable { limiter.reserve("/fapi/v3/account") })
            .isInstanceOfSatisfying<BinanceRateLimitException?>(
                BinanceRateLimitException::class.java,
                Consumer { exception: BinanceRateLimitException ->
                    Assertions.assertThat(exception.code).isEqualTo("BINANCE_RATE_LIMIT_COORDINATOR_UNAVAILABLE")
                    Assertions.assertThat(exception.isDefinitelyNotExecuted).isTrue()
                })
        val permit = BinanceRequestWeightLimiter.Permit(
            "fixture", "/fapi/v3/account",
            limiter.rule("/fapi/v3/account")
        )
        Assertions.assertThatThrownBy(ThrowingCallable { limiter.observe(permit, 200, "5", null) })
            .isInstanceOfSatisfying<BinanceRateLimitException?>(
                BinanceRateLimitException::class.java,
                Consumer { exception: BinanceRateLimitException ->
                    Assertions.assertThat(exception.isDefinitelyNotExecuted).isFalse()
                })
    }
}
