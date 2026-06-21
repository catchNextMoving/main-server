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
        assertThat(request.windowSizes()).containsExactly(12, 24, 48, 96);
        assertThat(request.workerCount()).isBetween(1, 4);
        assertThat(request.featureVersion()).isEqualTo("chart-window-v1");
        assertThat(request.startTime()).isEqualTo(Instant.parse("2024-01-01T00:00:00Z"));
        assertThat(request.endTime()).isEqualTo(Instant.parse("2024-03-01T00:00:00Z"));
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
