package wcwdfu.weasel.batch.search.feature

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import java.time.Instant

class ChartWindowFeatureGenerationRequestTest {
    @Test
    fun fromShouldUseSearchDefaults() {
        val request = ChartWindowFeatureGenerationRequest.from(
            MockEnvironment()
                .withProperty("start-month", "2024-01")
                .withProperty("end-month", "2024-02")
        )

        Assertions.assertThat<String?>(request.intervals)
            .containsExactly("5m", "15m", "30m", "1h", "4h", "1d", "3d", "1w")
        Assertions.assertThat<Int?>(request.windowSizes).containsExactly(12, 24, 48, 72, 96, 120, 144)
        Assertions.assertThat(request.workerCount).isBetween(1, 4)
        Assertions.assertThat(request.featureVersion).isEqualTo("chart-window-v1")
        Assertions.assertThat(request.startTime).isEqualTo(Instant.parse("2024-01-01T00:00:00Z"))
        Assertions.assertThat(request.endTime).isEqualTo(Instant.parse("2024-03-01T00:00:00Z"))
    }

    @Test
    fun fromShouldParseTargetMonth() {
        val request = ChartWindowFeatureGenerationRequest.from(
            MockEnvironment()
                .withProperty("target-month", "2024-05")
        )

        Assertions.assertThat(request.startTime).isEqualTo(Instant.parse("2024-05-01T00:00:00Z"))
        Assertions.assertThat(request.endTime).isEqualTo(Instant.parse("2024-06-01T00:00:00Z"))
    }

    @Test
    fun fromShouldParseTargetDay() {
        val request = ChartWindowFeatureGenerationRequest.from(
            MockEnvironment()
                .withProperty("target-day", "2024-05-17")
        )

        Assertions.assertThat(request.startTime).isEqualTo(Instant.parse("2024-05-17T00:00:00Z"))
        Assertions.assertThat(request.endTime).isEqualTo(Instant.parse("2024-05-18T00:00:00Z"))
    }

    @Test
    fun fromShouldParseSingleWindowSize() {
        val request = ChartWindowFeatureGenerationRequest.from(
            MockEnvironment()
                .withProperty("target-month", "2024-05")
                .withProperty("window-size", "144")
        )

        Assertions.assertThat<Int?>(request.windowSizes).containsExactly(144)
    }

    @Test
    fun fromShouldAllowExplicitExtendedWindowsForDailyOrHigherIntervals() {
        val request = ChartWindowFeatureGenerationRequest.from(
            MockEnvironment()
                .withProperty("target-month", "2024-05")
                .withProperty("intervals", "1d,3d,1w")
                .withProperty("window-sizes", "168,192,216,240")
        )

        Assertions.assertThat<String?>(request.intervals).containsExactly("1d", "3d", "1w")
        Assertions.assertThat<Int?>(request.windowSizes).containsExactly(168, 192, 216, 240)
    }

    @Test
    fun fromShouldRejectUnsupportedWindowSize() {
        val environment = MockEnvironment()
            .withProperty("start-month", "2024-01")
            .withProperty("end-month", "2024-01")
            .withProperty("window-sizes", "80")

        Assertions.assertThatThrownBy(ThrowingCallable { ChartWindowFeatureGenerationRequest.from(environment) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Unsupported window-size")
    }

    @Test
    fun fromShouldRejectExtendedWindowForIntradayInterval() {
        val environment = MockEnvironment()
            .withProperty("target-month", "2024-01")
            .withProperty("interval", "1h")
            .withProperty("window-size", "168")

        Assertions.assertThatThrownBy(ThrowingCallable { ChartWindowFeatureGenerationRequest.from(environment) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("No supported interval/window-size combination")
    }

    @Test
    fun fromShouldAllowMixedIntervalsWhenAtLeastOneCombinationIsSupported() {
        val request = ChartWindowFeatureGenerationRequest.from(
            MockEnvironment()
                .withProperty("target-month", "2024-01")
                .withProperty("intervals", "5m,1d")
                .withProperty("window-size", "168")
        )

        Assertions.assertThat<String?>(request.intervals).containsExactly("5m", "1d")
        Assertions.assertThat<Int?>(request.windowSizes).containsExactly(168)
    }

    @Test
    fun fromShouldRejectInvalidWorkerCount() {
        val environment = MockEnvironment()
            .withProperty("start-month", "2024-01")
            .withProperty("end-month", "2024-01")
            .withProperty("worker-count", "0")

        Assertions.assertThatThrownBy(ThrowingCallable { ChartWindowFeatureGenerationRequest.from(environment) })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("worker-count")
    }
}
