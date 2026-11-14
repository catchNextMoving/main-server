package wcwdfu.weasel.search.config

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.assertj.AssertableApplicationContext
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.context.runner.ContextConsumer
import java.time.Duration

class ChartSearchRateLimitPropertiesTest {
    @Test
    fun defaultsToTwentyRequestsInOneHour() {
        ApplicationContextRunner().withUserConfiguration(ChartSearchRateLimitProperties::class.java)
            .run(ContextConsumer { context: AssertableApplicationContext ->
                val properties: ChartSearchRateLimitProperties =
                    context.getBean<ChartSearchRateLimitProperties>(ChartSearchRateLimitProperties::class.java)
                Assertions.assertThat(properties.maxRequests()).isEqualTo(20)
                Assertions.assertThat(properties.window()).isEqualTo(Duration.ofHours(1))
            })
    }

    @Test
    fun supportsConfiguredLimits() {
        ApplicationContextRunner().withUserConfiguration(ChartSearchRateLimitProperties::class.java)
            .withPropertyValues(
                "app.chart-search.rate-limit.user-max-requests=5",
                "app.chart-search.rate-limit.window-seconds=120"
            ).run(ContextConsumer { context: AssertableApplicationContext ->
                val properties: ChartSearchRateLimitProperties =
                    context.getBean<ChartSearchRateLimitProperties>(ChartSearchRateLimitProperties::class.java)
                Assertions.assertThat(properties.maxRequests()).isEqualTo(5)
                Assertions.assertThat(properties.window()).isEqualTo(Duration.ofMinutes(2))
            })
    }

    @Test
    fun rejectsInvalidConfigurationInsteadOfSilentlyDisablingProtection() {
        Assertions.assertThatThrownBy(ThrowingCallable { ChartSearchRateLimitProperties(0, 3600) })
            .isInstanceOf(IllegalArgumentException::class.java)
        Assertions.assertThatThrownBy(ThrowingCallable { ChartSearchRateLimitProperties(20, 0) })
            .isInstanceOf(IllegalArgumentException::class.java)
        Assertions.assertThatThrownBy(ThrowingCallable { ChartSearchRateLimitProperties(-1, 3600) })
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
