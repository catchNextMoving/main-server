package wcwdfu.weasel.batch.binance.daily;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import wcwdfu.weasel.batch.binance.daily.preparation.DailySymbolSelectionMode;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;

class DailyMarketDataPipelineRequestTest {

    @Test
    void fromShouldKeepSourceAndFeatureIntervalsSeparate() {
        DailyMarketDataPipelineRequest request = DailyMarketDataPipelineRequest.from(
            new MockEnvironment()
                .withProperty("target-day", "2026-08-13")
                .withProperty("intervals", "TARGET")
                .withProperty("feature-intervals", "1h,4h,1d")
                .withProperty("feature-window-sizes", "24,48")
        );

        assertThat(request.sourceCheckRequest().intervals()).containsExactly("5m", "1h", "1d");
        assertThat(request.featureIntervals()).containsExactly("1h", "4h", "1d");
        assertThat(request.featureWindowSizes()).containsExactly(24, 48);
        assertThat(request.ingestionAttemptsPerRun()).isEqualTo(2);
        assertThat(request.ingestionLeaseDuration()).isEqualTo(Duration.ofMinutes(10));
        assertThat(request.pipelineLeaseDuration()).isEqualTo(Duration.ofMinutes(10));
        assertThat(request.featureRequest(java.util.List.of("BTCUSDT")).workerCount()).isEqualTo(1);
        assertThat(request.featureRequest(java.util.List.of("BTCUSDT")).startTime())
            .isEqualTo(Instant.parse("2026-08-13T00:00:00Z"));
    }

    @Test
    void attemptsPerRunShouldBeBounded() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("target-day", "2026-08-13")
            .withProperty("daily-ingestion-attempts-per-run", "11");

        assertThatThrownBy(() -> DailyMarketDataPipelineRequest.from(environment))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("between 1 and 10");
    }

    @Test
    void fromShouldRejectPartialSourceIntervals() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("target-day", "2026-08-13")
            .withProperty("intervals", "1h");

        assertThatThrownBy(() -> DailyMarketDataPipelineRequest.from(environment))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessage("run-daily-pipeline requires all source intervals: 5m,1h,1d");
    }

    @Test
    void manualShouldAllowSelectedSourceFamiliesAndDeriveFeatureIntervals() {
        DailyMarketDataManualRequest manualRequest = new DailyMarketDataManualRequest(
            LocalDate.parse("2026-08-13"),
            List.of("SPOT", "USD_M_FUTURES"),
            List.of("BTCUSDT"),
            List.of("1h", "1d"),
            List.of("USDT"),
            1L,
            "admin@example.com",
            null,
            Instant.parse("2026-08-19T00:00:00Z")
        );

        DailyMarketDataPipelineRequest request = DailyMarketDataPipelineRequest.manual(
            manualRequest,
            new MockEnvironment(),
            Clock.fixed(Instant.parse("2026-08-19T00:00:00Z"), ZoneOffset.UTC)
        );

        assertThat(request.sourceCheckRequest().intervals()).containsExactly("1h", "1d");
        assertThat(request.sourceCheckRequest().symbolSelectionMode())
            .isEqualTo(DailySymbolSelectionMode.MANUAL_EXPLICIT);
        assertThat(request.sourceCheckRequest().scopeKey()).endsWith("|MANUAL");
        assertThat(request.featureIntervals()).containsExactly("1h", "4h", "1d", "3d", "1w");
    }
}
