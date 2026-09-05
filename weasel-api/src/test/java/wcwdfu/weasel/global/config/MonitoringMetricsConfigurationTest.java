package wcwdfu.weasel.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.config.MeterFilter;
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@Tag("medium")
class MonitoringMetricsConfigurationTest {

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void productionEnvironmentControlsHistogramAndTomcatInstrumentation(boolean enabled) {
        new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(MetricsAutoConfiguration.class))
            .withPropertyValues("spring.config.location=file:src/main/resources/application.properties",
                "spring.profiles.active=prod", "MONITORING_ENABLED=" + enabled)
            .run(context -> {
                assertThat(context).hasNotFailed();
                var filter = context.getBean(MeterFilter.class);
                for (String name : new String[]{"http.server.requests", "http.client.requests", "weasel.search.completion"}) {
                    var id = new Meter.Id(name, Tags.empty(), null, null, Meter.Type.TIMER);
                    var config = filter.configure(id, DistributionStatisticConfig.DEFAULT);
                    assertThat(config.isPercentileHistogram()).isEqualTo(enabled);
                    assertThat(filter.map(id).getTag("service")).isEqualTo("weasel-api");
                    assertThat(filter.map(id).getTag("environment")).isEqualTo("prod");
                }
                assertThat(context.getEnvironment().getProperty("server.tomcat.mbeanregistry.enabled", Boolean.class))
                    .isEqualTo(enabled);
            });
    }
}
