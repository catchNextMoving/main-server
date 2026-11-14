package wcwdfu.weasel.search.config

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.assertj.AssertableApplicationContext
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.boot.test.context.runner.ContextConsumer

class ChartSearchStreamConnectionPropertiesTest {
    @Test
    fun defaultsToFourConnectionsAndOneMinuteLease() {
        ApplicationContextRunner().withUserConfiguration(ChartSearchStreamConnectionProperties::class.java)
            .run(ContextConsumer { context: AssertableApplicationContext ->
                val properties: ChartSearchStreamConnectionProperties =
                    context.getBean<ChartSearchStreamConnectionProperties>(ChartSearchStreamConnectionProperties::class.java)
                Assertions.assertThat(properties.maxConnections()).isEqualTo(4)
                Assertions.assertThat(properties.leaseMillis()).isEqualTo(60000)
                Assertions.assertThat(properties.namespace()).isEqualTo("weasel:chart-search:connections")
            })
    }

    @Test
    fun rejectsInvalidLimitsAndHeartbeatThatCannotRenewInTime() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            ChartSearchStreamConnectionProperties(
                0,
                60000,
                "test",
                15000
            )
        })
            .isInstanceOf(IllegalArgumentException::class.java)
        Assertions.assertThatThrownBy(ThrowingCallable {
            ChartSearchStreamConnectionProperties(
                4,
                15000,
                "test",
                15000
            )
        })
            .isInstanceOf(IllegalArgumentException::class.java)
        Assertions.assertThatThrownBy(ThrowingCallable { ChartSearchStreamConnectionProperties(4, 60000, " ", 15000) })
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
