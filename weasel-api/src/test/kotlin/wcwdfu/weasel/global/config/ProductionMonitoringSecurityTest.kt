package wcwdfu.weasel.global.config

import kotlin.streams.asStream
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.slf4j.LoggerFactory
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import tools.jackson.databind.json.JsonMapper

// Run the same authentication, OAuth/session isolation and health contracts in production.
@ActiveProfiles(value = ["prod"], inheritProfiles = false)
@TestPropertySource(properties = ["app.frontend.base-url=http://localhost:5173"])
class ProductionMonitoringSecurityTest : SecurityConfigTest() {
    @Test
    @ExtendWith(OutputCaptureExtension::class)
    fun productionLogsAreSingleLineJsonWithExceptionDetails(output: CapturedOutput) {
        LoggerFactory.getLogger(javaClass)
            .error("monitoring-log-contract\nsecond line", IllegalStateException("test failure"))
        val line: String = output.getOut().lineSequence().asStream()
            .filter { value: String -> value.contains("monitoring-log-contract") }.findFirst().orElseThrow()
        val log = JsonMapper().readTree(line)
        Assertions.assertThat(log.path("service").asString()).isEqualTo("weasel-api")
        Assertions.assertThat(log.path("environment").asString()).isEqualTo("prod")
        Assertions.assertThat(log.path("level").asString()).isEqualTo("ERROR")
        Assertions.assertThat(log.path("message").asString()).isEqualTo("monitoring-log-contract\nsecond line")
        Assertions.assertThat(log.path("stack_trace").asString()).contains("IllegalStateException: test failure")
        Assertions.assertThat(log.has("instance")).isTrue()
        Assertions.assertThat(log.has("deployment_slot")).isTrue()
    }
}
