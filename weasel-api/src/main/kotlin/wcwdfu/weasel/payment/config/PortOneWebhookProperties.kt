package wcwdfu.weasel.payment.config

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.time.Duration

@Component
class PortOneWebhookProperties(@param:Value("\${portone.webhook.secret:}") private val webhookSecret: String) {
    private val timestampTolerance: Duration?

    init { this.timestampTolerance = DEFAULT_TOLERANCE }

    fun webhookSecret(): String { return webhookSecret }

    fun timestampTolerance(): Duration? { return timestampTolerance }

    fun validateReady() {
        check(!webhookSecret.isJavaBlank()) { "PortOne webhook secret is not configured." }
    }

    companion object { private val DEFAULT_TOLERANCE: Duration? = Duration.ofMinutes(5) }
}
