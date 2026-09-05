package wcwdfu.weasel.global.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import tools.jackson.databind.json.JsonMapper;

// Run the same authentication, OAuth/session isolation and health contracts in production.
@ActiveProfiles(value = "prod", inheritProfiles = false)
@TestPropertySource(properties = "app.frontend.base-url=http://localhost:5173")
class ProductionMonitoringSecurityTest extends SecurityConfigTest {

    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void productionLogsAreSingleLineJsonWithExceptionDetails(CapturedOutput output) {
        LoggerFactory.getLogger(getClass()).error("monitoring-log-contract\nsecond line", new IllegalStateException("test failure"));
        var line = output.getOut().lines().filter(value -> value.contains("monitoring-log-contract")).findFirst().orElseThrow();
        var log = new JsonMapper().readTree(line);
        assertThat(log.path("service").asString()).isEqualTo("weasel-api");
        assertThat(log.path("environment").asString()).isEqualTo("prod");
        assertThat(log.path("level").asString()).isEqualTo("ERROR");
        assertThat(log.path("message").asString()).isEqualTo("monitoring-log-contract\nsecond line");
        assertThat(log.path("stack_trace").asString()).contains("IllegalStateException: test failure");
        assertThat(log.has("instance")).isTrue();
        assertThat(log.has("deployment_slot")).isTrue();
    }
}
