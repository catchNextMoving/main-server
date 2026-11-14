package wcwdfu.weasel.payment.infra

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.Base64

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.server.ResponseStatusException
import wcwdfu.weasel.payment.config.PortOneWebhookProperties
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.*
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Component
class StandardWebhookVerifier(private val properties: PortOneWebhookProperties, private val clock: Clock) {
    @Autowired
    constructor(properties: PortOneWebhookProperties) : this(properties, Clock.systemUTC())

    fun verify(rawPayload: String?, headers: HttpHeaders): VerifiedWebhook {
        properties.validateReady()
        if (rawPayload == null) throw invalid("Webhook payload is required.")

        val webhookId = requiredHeader(headers, "webhook-id")
        val timestampText = requiredHeader(headers, "webhook-timestamp")
        val signatureHeader = requiredHeader(headers, "webhook-signature")
        validateMetadata(webhookId, timestampText)

        val expectedSignature = sign(webhookId, timestampText, rawPayload)
        for (signature in signatureHeader.split("\\s+".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray()) {
            if (signature.startsWith(SIGNATURE_PREFIX)) {
                val actualSignature = decodeBase64(signature.substring(SIGNATURE_PREFIX.length))
                if (MessageDigestSupport.constantTimeEquals(expectedSignature, actualSignature)) {
                    return VerifiedWebhook(webhookId)
                }
            }
        }
        throw invalid("Webhook signature verification failed.")
    }

    private fun validateMetadata(webhookId: String, timestampText: String) {
        if (webhookId.contains(".") || timestampText.contains(".")) throw invalid("Invalid webhook metadata.")
        val timestampSeconds: Long
        try { timestampSeconds = timestampText.toLong() } catch (exception: NumberFormatException) {
            throw invalid("Invalid webhook timestamp.")
        }

        val timestamp = Instant.ofEpochSecond(timestampSeconds)
        val age = Duration.between(timestamp, Instant.now(clock)).abs()
        if (age.compareTo(properties.timestampTolerance()) > 0) {
            throw invalid("Webhook timestamp is outside tolerance.")
        }
    }

    private fun sign(webhookId: String?, timestampText: String?, rawPayload: String?): ByteArray? {
        try {
            val mac = Mac.getInstance(HMAC_ALGORITHM)
            mac.init(SecretKeySpec(secretBytes(), HMAC_ALGORITHM))
            val signedContent = webhookId + "." + timestampText + "." + rawPayload
            return mac.doFinal(signedContent.toByteArray(StandardCharsets.UTF_8))
        } catch (exception: Exception) {
            throw invalid("Failed to verify webhook signature.")
        }
    }

    private fun secretBytes(): ByteArray? {
        val secret = properties.webhookSecret()
        if (secret.startsWith(SECRET_PREFIX)) return decodeBase64(secret.substring(SECRET_PREFIX.length))
        return secret.toByteArray(StandardCharsets.UTF_8)
    }

    private fun decodeBase64(value: String?): ByteArray? {
        try { return Base64.getDecoder().decode(value) } catch (exception: IllegalArgumentException) {
            throw invalid("Invalid webhook signature encoding.")
        }
    }

    private fun requiredHeader(headers: HttpHeaders, name: String): String {
        val value = headers.getFirst(name)
        if (value == null || value.isJavaBlank()) throw invalid("Missing webhook header: " + name)
        return value
    }

    private fun invalid(reason: String?): ResponseStatusException {
        return ResponseStatusException(HttpStatus.BAD_REQUEST, reason)
    }

    private object MessageDigestSupport {
        fun constantTimeEquals(expected: ByteArray?, actual: ByteArray?): Boolean {
            if (expected == null || actual == null) return false
            if (expected.size != actual.size) return false
            var diff = 0
            for (index in expected.indices) diff = diff or (expected[index].toInt() xor actual[index].toInt())
            return diff == 0
        }
    }

    companion object {
        private const val HMAC_ALGORITHM = "HmacSHA256"
        private const val SIGNATURE_PREFIX = "v1,"
        private const val SECRET_PREFIX = "whsec_"
    }
}
