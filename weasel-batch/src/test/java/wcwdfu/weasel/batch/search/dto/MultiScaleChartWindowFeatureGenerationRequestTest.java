package wcwdfu.weasel.batch.search.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class MultiScaleChartWindowFeatureGenerationRequestTest {

    @Test
    void fromShouldUseMultiScaleDefaults() {
        MultiScaleChartWindowFeatureGenerationRequest request =
            MultiScaleChartWindowFeatureGenerationRequest.from(
                new MockEnvironment().withProperty("target-month", "2024-05")
            );

        assertThat(request.rawWindowSizes()).containsExactly(72, 96, 120, 144);
        assertThat(request.embeddingResolution()).isEqualTo(96);
        assertThat(request.featureVersion()).isEqualTo("chart-multi-scale-v1");
    }

    @Test
    void fromShouldParseSelectedRawWindowSizes() {
        MultiScaleChartWindowFeatureGenerationRequest request =
            MultiScaleChartWindowFeatureGenerationRequest.from(
                new MockEnvironment()
                    .withProperty("target-month", "2024-05")
                    .withProperty("raw-window-sizes", "72,144")
            );

        assertThat(request.rawWindowSizes()).containsExactly(72, 144);
    }

    @Test
    void fromShouldRejectUnsupportedEmbeddingResolution() {
        MockEnvironment environment = new MockEnvironment()
            .withProperty("target-month", "2024-05")
            .withProperty("embedding-resolution", "144");

        assertThatThrownBy(() -> MultiScaleChartWindowFeatureGenerationRequest.from(environment))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("embedding-resolution");
    }
}
