package wcwdfu.weasel.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

@Tag("medium")
class LocalMonitoringActivationTest {

    private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
        .withUserConfiguration(LocalMonitoringSecurityConfig.class);

    @Test
    void localMonitoringIsOptIn() {
        contextRunner.withPropertyValues("spring.profiles.active=local").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(LocalMonitoringSecurityConfig.class);
        });
    }

    @Test
    void localMonitoringCannotActivateInProduction() {
        contextRunner.withPropertyValues("spring.profiles.active=prod", "app.monitoring.enabled=true")
            .run(context -> {
                assertThat(context).hasNotFailed();
                assertThat(context).doesNotHaveBean(LocalMonitoringSecurityConfig.class);
            });
    }
}
