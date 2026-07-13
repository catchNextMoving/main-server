package wcwdfu.weasel.batch.search.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class ChartWindowFeatureGenerationRequestTest {

    @Test
    void fromShouldUseSearchDefaults() {
        ChartWindowFeatureGenerationRequest request = ChartWindowFeatureGenerationRequest.from(
            new MockEnvironment()
                .withProperty("start-month", "2024-01")
                .withProperty("end-month", "2024-02")
        );

        assertThat(request.intervals()).containsExactly("1h", "4h", "1d", "3d", "1w");
        assertThat(request.windowSizes()).containsExactly(12, 24, 48, 72, 96, 120, 144);
        assertThat(request.workerCount()).isBetween(1, 4);
        assertThat(request.featureVersion()).isEqualTo("chart-window-v1");
        assertThat(request.startTime()).isEqualTo(Instant.parse("2024-01-01T00:00:00Z"));
        assertThat(request.endTime()).isEqualTo(Instant.parse("2024-03-01T00:00:00Z"));
    }

    @Test
    void fromShouldParseTargetMonth() {
        ChartWindowFeatureGenerationRequest request = ChartWindowFeatureGenerationRequest.from(
            new MockEnvironment()
                .withProperty("target-month", "2024-05")
        );

        assertThat(request.startTime()).isEqualTo(Instant.parse("2024-05-01T00:00:00Z"));
        assertThat(request.endTime()).isEqualTo(Instant.parse("2024-06-01T00:00:00Z"));
    }

    @Test
    void fromShouldParseTargetDay() {
        ChartWindowFeatureGenerationRequest request = ChartWindowFeatureGenerationRequest.from(
            new MockEnvironment()
                .withProperty("target-day", "2024-05-17")
        );

        assertThat(request.startTime()).isEqualTo(Instant.parse("2024-05-17T00:00:00Z"));
        assertThat(request.endTime()).isEqualTo(Instant.parse("2024-05-18T00:00:00Z"));
    }

    @Test
    void fromShouldParseSingleExtendedWindowSize() {
        ChartWindowFeatureGenerationRequest request = ChartWindowFeatureGenerationRequest.from(
            new MockEnvironment()
                .withProperty("target-month", "2024-05")
                .withProperty("window-size", "144")
        );

        assertThat(request.windowSizes()).containsExactly(144);
    }

    @Test
    void fromShouldRejectUnsupportedWindowSize() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("start-month", "2024-01")
            .withProperty("end-month", "2024-01")
            .withProperty("window-sizes", "80");

        assertThatThrownBy(() -> ChartWindowFeatureGenerationRequest.from(environment))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("Unsupported window-size");
    }

    @Test
    void fromShouldRejectInvalidWorkerCount() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("start-month", "2024-01")
            .withProperty("end-month", "2024-01")
            .withProperty("worker-count", "0");

        assertThatThrownBy(() -> ChartWindowFeatureGenerationRequest.from(environment))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("worker-count");
    }
}
