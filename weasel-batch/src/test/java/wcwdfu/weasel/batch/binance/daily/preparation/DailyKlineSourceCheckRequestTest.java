package wcwdfu.weasel.batch.binance.daily.preparation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import wcwdfu.weasel.market.symbol.domain.MarketType;

class DailyKlineSourceCheckRequestTest {

    private static final Clock CLOCK = Clock.fixed(
        Instant.parse("2026-08-14T03:00:00Z"),
        ZoneOffset.UTC
    );

    @Test
    void fromDefaultsToPreviousUtcDayAndSettledScope() {
        DailyKlineSourceCheckRequest request = DailyKlineSourceCheckRequest.from(
            new MockEnvironment(),
            CLOCK
        );

        assertThat(request.targetDay()).hasToString("2026-08-13");
        assertThat(request.marketTypes()).containsExactly(MarketType.SPOT, MarketType.USD_M_FUTURES);
        assertThat(request.symbols()).isEmpty();
        assertThat(request.quoteAssets()).containsExactly("USDT");
        assertThat(request.intervals()).containsExactly("5m", "1h", "1d");
        assertThat(request.sourceDelayWarningAttempts()).isEqualTo(3);
        assertThat(request.sourceStaleAttempts()).isEqualTo(6);
        assertThat(request.pipelineFailureLimit()).isEqualTo(3);
        assertThat(request.sourceCheckRetryInterval()).isEqualTo(Duration.ofHours(4));
        assertThat(request.sourceCheckWorkerCount()).isEqualTo(12);
    }

    @Test
    void scopeKeyIsStableRegardlessOfInputOrder() {
        MockEnvironment first = new MockEnvironment()
            .withProperty("market-types", "SPOT,USD_M_FUTURES")
            .withProperty("symbols", "BTCUSDT,ETHUSDT")
            .withProperty("quote-assets", "USDT,USDC")
            .withProperty("intervals", "5m,1d");
        MockEnvironment second = new MockEnvironment()
            .withProperty("market-types", "USD_M_FUTURES,SPOT")
            .withProperty("symbols", "ETHUSDT,BTCUSDT")
            .withProperty("quote-assets", "USDC,USDT")
            .withProperty("intervals", "1d,5m");

        assertThat(DailyKlineSourceCheckRequest.from(first, CLOCK).scopeKey())
            .isEqualTo(DailyKlineSourceCheckRequest.from(second, CLOCK).scopeKey());
    }

    @Test
    void fromUsesExplicitSymbolsAsDailyManifestFilter() {
        DailyKlineSourceCheckRequest request = DailyKlineSourceCheckRequest.from(
            new MockEnvironment().withProperty("symbols", "btcusdt,ETHUSDT,btcusdt"),
            CLOCK
        );

        assertThat(request.symbols()).containsExactly("BTCUSDT", "ETHUSDT");
        assertThat(request.scopeKey()).contains("|BTCUSDT,ETHUSDT|");
    }

    @Test
    void fromUsesConfiguredSourceCheckRetryInterval() {
        DailyKlineSourceCheckRequest request = DailyKlineSourceCheckRequest.from(
            new MockEnvironment().withProperty("source-check-retry-minutes", "90"),
            CLOCK
        );

        assertThat(request.sourceCheckRetryInterval()).isEqualTo(Duration.ofMinutes(90));
    }

    @Test
    void fromPersistsConfiguredPipelineFailureLimitInTheRequest() {
        DailyKlineSourceCheckRequest request = DailyKlineSourceCheckRequest.from(
            new MockEnvironment().withProperty("pipeline-failure-limit", "5"),
            CLOCK
        );

        assertThat(request.pipelineFailureLimit()).isEqualTo(5);
    }

    @Test
    void fromRejectsUnboundedWorkerCount() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("source-check-worker-count", "33");

        assertThatThrownBy(() -> DailyKlineSourceCheckRequest.from(environment, CLOCK))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("source-check-worker-count must be between 1 and 32.");
    }

    @Test
    void fromRejectsStaleThresholdNotGreaterThanWarningThreshold() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("source-delay-warning-attempts", "6")
            .withProperty("source-stale-attempts", "6");

        assertThatThrownBy(() -> DailyKlineSourceCheckRequest.from(environment, CLOCK))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("source-stale-attempts must be greater than source-delay-warning-attempts.");
    }
}
