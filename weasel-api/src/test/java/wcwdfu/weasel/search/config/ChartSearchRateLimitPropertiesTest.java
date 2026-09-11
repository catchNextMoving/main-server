package wcwdfu.weasel.search.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class ChartSearchRateLimitPropertiesTest {

    @Test
    void defaultsToTwentyRequestsInOneHour() {
        new ApplicationContextRunner().withUserConfiguration(ChartSearchRateLimitProperties.class).run(context -> {
            var properties = context.getBean(ChartSearchRateLimitProperties.class);
            assertThat(properties.maxRequests()).isEqualTo(20);
            assertThat(properties.window()).isEqualTo(Duration.ofHours(1));
        });
    }

    @Test
    void supportsConfiguredLimits() {
        new ApplicationContextRunner().withUserConfiguration(ChartSearchRateLimitProperties.class)
            .withPropertyValues(
                "app.chart-search.rate-limit.user-max-requests=5",
                "app.chart-search.rate-limit.window-seconds=120"
            ).run(context -> {
                var properties = context.getBean(ChartSearchRateLimitProperties.class);
                assertThat(properties.maxRequests()).isEqualTo(5);
                assertThat(properties.window()).isEqualTo(Duration.ofMinutes(2));
            });
    }

    @Test
    void rejectsInvalidConfigurationInsteadOfSilentlyDisablingProtection() {
        assertThatThrownBy(() -> new ChartSearchRateLimitProperties(0, 3600))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ChartSearchRateLimitProperties(20, 0))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ChartSearchRateLimitProperties(-1, 3600))
            .isInstanceOf(IllegalArgumentException.class);
    }
}
