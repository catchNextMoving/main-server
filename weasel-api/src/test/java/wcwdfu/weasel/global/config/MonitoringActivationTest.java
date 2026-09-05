package wcwdfu.weasel.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

@Tag("medium")
class MonitoringActivationTest {

    private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
        .withUserConfiguration(MonitoringSecurityConfig.class, TestWebConfiguration.class,
            SecurityConfigTest.MetricsController.class);

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    static class TestWebConfiguration {
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "prod"})
    void disabledMonitoringRejectsAnonymousAndApplicationSessions(String profile) {
        contextRunner.withPropertyValues("spring.profiles.active=" + profile).run(context -> {
            assertThat(context).hasNotFailed();
            var mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
            mvc.perform(get("/actuator/prometheus")).andExpect(status().isForbidden());
            mvc.perform(get("/actuator/prometheus").with(oauth2Login())).andExpect(status().isForbidden());
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void enabledMonitoringCannotStartWithoutNonBlankPassword(String password) {
        contextRunner.withPropertyValues("spring.profiles.active=prod", "app.monitoring.enabled=true",
            "app.monitoring.password=" + password).run(context -> {
                assertThat(context).hasFailed();
                assertThat(context.getStartupFailure()).hasRootCauseInstanceOf(IllegalArgumentException.class);
            });
    }
}
