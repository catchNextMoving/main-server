package wcwdfu.weasel.batch.binance.daily.preparation

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import wcwdfu.weasel.market.symbol.domain.MarketType
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class DailyKlineSourceCheckRequestTest {
    @Test
    fun fromDefaultsToPreviousUtcDayAndSettledScope() {
        val request = DailyKlineSourceCheckRequest.from(
            MockEnvironment(),
            CLOCK
        )

        Assertions.assertThat(request.targetDay).hasToString("2026-08-13")
        Assertions.assertThat<MarketType?>(request.marketTypes)
            .containsExactly(MarketType.SPOT, MarketType.USD_M_FUTURES)
        Assertions.assertThat<String?>(request.symbols).isEmpty()
        Assertions.assertThat<String?>(request.quoteAssets).containsExactly("USDT")
        Assertions.assertThat<String?>(request.intervals).containsExactly("5m", "1h", "1d")
        Assertions.assertThat(request.sourceDelayWarningAttempts).isEqualTo(3)
        Assertions.assertThat(request.sourceStaleAttempts).isEqualTo(6)
        Assertions.assertThat(request.pipelineFailureLimit).isEqualTo(3)
        Assertions.assertThat(request.sourceCheckRetryInterval).isEqualTo(Duration.ofHours(4))
        Assertions.assertThat(request.sourceCheckWorkerCount).isEqualTo(12)
    }

    @Test
    fun scopeKeyIsStableRegardlessOfInputOrder() {
        val first = MockEnvironment()
            .withProperty("market-types", "SPOT,USD_M_FUTURES")
            .withProperty("symbols", "BTCUSDT,ETHUSDT")
            .withProperty("quote-assets", "USDT,USDC")
            .withProperty("intervals", "5m,1d")
        val second = MockEnvironment()
            .withProperty("market-types", "USD_M_FUTURES,SPOT")
            .withProperty("symbols", "ETHUSDT,BTCUSDT")
            .withProperty("quote-assets", "USDC,USDT")
            .withProperty("intervals", "1d,5m")

        Assertions.assertThat(DailyKlineSourceCheckRequest.from(first, CLOCK).scopeKey())
            .isEqualTo(DailyKlineSourceCheckRequest.from(second, CLOCK).scopeKey())
    }

    @Test
    fun fromUsesExplicitSymbolsAsDailyManifestFilter() {
        val request = DailyKlineSourceCheckRequest.from(
            MockEnvironment().withProperty("symbols", "btcusdt,ETHUSDT,btcusdt"),
            CLOCK
        )

        Assertions.assertThat<String?>(request.symbols).containsExactly("BTCUSDT", "ETHUSDT")
        Assertions.assertThat(request.scopeKey()).contains("|BTCUSDT,ETHUSDT|")
    }

    @Test
    fun fromUsesConfiguredSourceCheckRetryInterval() {
        val request = DailyKlineSourceCheckRequest.from(
            MockEnvironment().withProperty("source-check-retry-minutes", "90"),
            CLOCK
        )

        Assertions.assertThat(request.sourceCheckRetryInterval).isEqualTo(Duration.ofMinutes(90))
    }

    @Test
    fun fromPersistsConfiguredPipelineFailureLimitInTheRequest() {
        val request = DailyKlineSourceCheckRequest.from(
            MockEnvironment().withProperty("pipeline-failure-limit", "5"),
            CLOCK
        )

        Assertions.assertThat(request.pipelineFailureLimit).isEqualTo(5)
    }

    @Test
    fun fromRejectsUnboundedWorkerCount() {
        val environment = MockEnvironment()
            .withProperty("source-check-worker-count", "33")

        Assertions.assertThatThrownBy(ThrowingCallable { DailyKlineSourceCheckRequest.from(environment, CLOCK) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("source-check-worker-count must be between 1 and 32.")
    }

    @Test
    fun fromRejectsStaleThresholdNotGreaterThanWarningThreshold() {
        val environment = MockEnvironment()
            .withProperty("source-delay-warning-attempts", "6")
            .withProperty("source-stale-attempts", "6")

        Assertions.assertThatThrownBy(ThrowingCallable { DailyKlineSourceCheckRequest.from(environment, CLOCK) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("source-stale-attempts must be greater than source-delay-warning-attempts.")
    }

    companion object {
        private val CLOCK: Clock = Clock.fixed(
            Instant.parse("2026-08-14T03:00:00Z"),
            ZoneOffset.UTC
        )
    }
}
