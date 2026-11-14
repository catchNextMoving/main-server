package wcwdfu.weasel.global.config

import io.micrometer.core.instrument.Meter
import io.micrometer.core.instrument.Tags
import io.micrometer.core.instrument.config.MeterFilter
import io.micrometer.core.instrument.distribution.DistributionStatisticConfig
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.autoconfigure.AutoConfigurations
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer
import org.springframework.boot.test.context.assertj.AssertableApplicationContext
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.context.runner.ContextConsumer

@Tag("medium")
class MonitoringMetricsConfigurationTest {
    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun productionEnvironmentControlsHistogramAndTomcatInstrumentation(enabled: Boolean) {
        ApplicationContextRunner()
            .withInitializer(ConfigDataApplicationContextInitializer())
            .withConfiguration(AutoConfigurations.of(MetricsAutoConfiguration::class.java))
            .withPropertyValues(
                "spring.config.location=file:src/main/resources/application.properties",
                "spring.profiles.active=prod", "MONITORING_ENABLED=" + enabled
            )
            .run(ContextConsumer { context: AssertableApplicationContext ->
                Assertions.assertThat(context)
                    .hasNotFailed()
                val filter: MeterFilter = context.getBean<MeterFilter>(MeterFilter::class.java)
                for (name in arrayOf<String>(
                    "http.server.requests",
                    "http.client.requests",
                    "weasel.search.completion"
                )) {
                    val id = Meter.Id(name, Tags.empty(), null, null, Meter.Type.TIMER)
                    val config = filter.configure(id, DistributionStatisticConfig.DEFAULT)
                    Assertions.assertThat(config!!.isPercentileHistogram()).isEqualTo(enabled)
                    Assertions.assertThat(filter.map(id).getTag("service")).isEqualTo("weasel-api")
                    Assertions.assertThat(filter.map(id).getTag("environment")).isEqualTo("prod")
                }
                Assertions.assertThat(
                    context.getEnvironment()
                        .getProperty<Boolean>("server.tomcat.mbeanregistry.enabled", Boolean::class.java)
                )
                    .isEqualTo(enabled)
            })
    }
}
