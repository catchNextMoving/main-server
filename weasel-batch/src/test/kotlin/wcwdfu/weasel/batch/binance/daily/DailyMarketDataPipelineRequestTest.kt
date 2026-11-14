package wcwdfu.weasel.batch.binance.daily

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import wcwdfu.weasel.batch.binance.daily.preparation.DailySymbolSelectionMode
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import java.time.*

class DailyMarketDataPipelineRequestTest {
    @Test
    fun fromShouldKeepSourceAndFeatureIntervalsSeparate() {
        val request = DailyMarketDataPipelineRequest.from(
            MockEnvironment()
                .withProperty("target-day", "2026-08-13")
                .withProperty("intervals", "TARGET")
                .withProperty("feature-intervals", "1h,4h,1d")
                .withProperty("feature-window-sizes", "24,48")
        )

        Assertions.assertThat<String?>(request.sourceCheckRequest!!.intervals).containsExactly("5m", "1h", "1d")
        Assertions.assertThat<String?>(request.featureIntervals).containsExactly("1h", "4h", "1d")
        Assertions.assertThat<Int?>(request.featureWindowSizes).containsExactly(24, 48)
        Assertions.assertThat(request.ingestionAttemptsPerRun).isEqualTo(2)
        Assertions.assertThat(request.ingestionLeaseDuration).isEqualTo(Duration.ofMinutes(10))
        Assertions.assertThat(request.pipelineLeaseDuration).isEqualTo(Duration.ofMinutes(10))
        Assertions.assertThat(request.featureRequest(mutableListOf<String>("BTCUSDT")).workerCount).isEqualTo(1)
        Assertions.assertThat(request.featureRequest(mutableListOf<String>("BTCUSDT")).startTime)
            .isEqualTo(Instant.parse("2026-08-13T00:00:00Z"))
    }

    @Test
    fun attemptsPerRunShouldBeBounded() {
        val environment = MockEnvironment()
            .withProperty("target-day", "2026-08-13")
            .withProperty("daily-ingestion-attempts-per-run", "11")

        Assertions.assertThatThrownBy(ThrowingCallable { DailyMarketDataPipelineRequest.from(environment) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("between 1 and 10")
    }

    @Test
    fun fromShouldRejectPartialSourceIntervals() {
        val environment = MockEnvironment()
            .withProperty("target-day", "2026-08-13")
            .withProperty("intervals", "1h")

        Assertions.assertThatThrownBy(ThrowingCallable { DailyMarketDataPipelineRequest.from(environment) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessage("run-daily-pipeline requires all source intervals: 5m,1h,1d")
    }

    @Test
    fun manualShouldAllowSelectedSourceFamiliesAndDeriveFeatureIntervals() {
        val manualRequest = DailyMarketDataManualRequest(
            LocalDate.parse("2026-08-13"),
            mutableListOf<String>("SPOT", "USD_M_FUTURES"),
            mutableListOf<String>("BTCUSDT"),
            mutableListOf<String>("1h", "1d"),
            mutableListOf<String>("USDT"),
            1L,
            "admin@example.com",
            null,
            Instant.parse("2026-08-19T00:00:00Z")
        )

        val request = DailyMarketDataPipelineRequest.manual(
            manualRequest,
            MockEnvironment(),
            Clock.fixed(Instant.parse("2026-08-19T00:00:00Z"), ZoneOffset.UTC)
        )

        Assertions.assertThat<String?>(request.sourceCheckRequest!!.intervals).containsExactly("1h", "1d")
        Assertions.assertThat<DailySymbolSelectionMode?>(request.sourceCheckRequest.symbolSelectionMode)
            .isEqualTo(DailySymbolSelectionMode.MANUAL_EXPLICIT)
        Assertions.assertThat(request.sourceCheckRequest.scopeKey()).endsWith("|MANUAL")
        Assertions.assertThat<String?>(request.featureIntervals).containsExactly("1h", "4h", "1d", "3d", "1w")
    }
}
