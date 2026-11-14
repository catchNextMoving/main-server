package wcwdfu.weasel.payment

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.web.server.ResponseStatusException
import wcwdfu.weasel.payment.config.PortOneWebhookProperties
import wcwdfu.weasel.payment.infra.StandardWebhookVerifier

class StandardWebhookVerifierTest {
    private val verifier = StandardWebhookVerifier(PortOneWebhookProperties("test-secret"))

    @Test
    fun missingHeadersRemainBadRequests() {
        assertThatThrownBy { verifier.verify("{}", HttpHeaders()) }
            .isInstanceOfSatisfying(ResponseStatusException::class.java) {
                assertThat(it.statusCode.value()).isEqualTo(400)
                assertThat(it.reason).isEqualTo("Missing webhook header: webhook-id")
            }
    }

    @Test
    fun missingPayloadRemainsABadRequest() {
        assertThatThrownBy { verifier.verify(null, HttpHeaders()) }
            .isInstanceOfSatisfying(ResponseStatusException::class.java) {
                assertThat(it.statusCode.value()).isEqualTo(400)
                assertThat(it.reason).isEqualTo("Webhook payload is required.")
            }
    }
}
