package wcwdfu.weasel.global.config

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.test.context.assertj.AssertableWebApplicationContext
import org.springframework.boot.test.context.runner.ContextConsumer
import org.springframework.boot.test.context.runner.WebApplicationContextRunner
import org.springframework.context.annotation.Configuration
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.servlet.config.annotation.EnableWebMvc
import wcwdfu.weasel.global.config.SecurityConfigTest.MetricsController

@Tag("medium")
class MonitoringActivationTest {
    private val contextRunner = WebApplicationContextRunner()
        .withUserConfiguration(
            MonitoringSecurityConfig::class.java, TestWebConfiguration::class.java,
            MetricsController::class.java
        )

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    class TestWebConfiguration

    @ParameterizedTest
    @ValueSource(strings = ["local", "prod"])
    fun disabledMonitoringRejectsAnonymousAndApplicationSessions(profile: String?) {
        contextRunner.withPropertyValues("spring.profiles.active=" + profile)
            .run(ContextConsumer { context: AssertableWebApplicationContext ->
                Assertions.assertThat(context)
                    .hasNotFailed()
                val mvc = MockMvcBuilders.webAppContextSetup(context)
                    .apply<DefaultMockMvcBuilder>(SecurityMockMvcConfigurers.springSecurity()).build()
                mvc.perform(MockMvcRequestBuilders.get("/actuator/prometheus"))
                    .andExpect(MockMvcResultMatchers.status().isForbidden())
                mvc.perform(
                    MockMvcRequestBuilders.get("/actuator/prometheus")
                        .with(SecurityMockMvcRequestPostProcessors.oauth2Login())
                ).andExpect(MockMvcResultMatchers.status().isForbidden())
            })
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "   "])
    fun enabledMonitoringCannotStartWithoutNonBlankPassword(password: String?) {
        contextRunner.withPropertyValues(
            "spring.profiles.active=prod", "app.monitoring.enabled=true",
            "app.monitoring.password=" + password
        ).run(ContextConsumer { context: AssertableWebApplicationContext ->
            Assertions.assertThat(context).hasFailed()
            Assertions.assertThat<Throwable?>(context.getStartupFailure())
                .hasRootCauseInstanceOf(IllegalArgumentException::class.java)
        })
    }
}
