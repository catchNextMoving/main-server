package wcwdfu.weasel.user.identity.service

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.HexFormat

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.nio.charset.StandardCharsets
import java.util.*
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

@Service
class IdentityHashService(@param:Value("\${app.identity.hash-secret}") private val hashSecret: String) {
    fun hmacSha256(value: String): String? {
        check(!hashSecret.isJavaBlank()) { "Identity hash secret is not configured." }
        try {
            val mac = Mac.getInstance(HMAC_ALGORITHM)
            mac.init(SecretKeySpec(hashSecret.toByteArray(StandardCharsets.UTF_8), HMAC_ALGORITHM))
            return HexFormat.of().formatHex(mac.doFinal(value.toByteArray(StandardCharsets.UTF_8)))
        } catch (exception: Exception) {
            throw IllegalStateException("Failed to hash identity value.", exception)
        }
    }

    companion object { private const val HMAC_ALGORITHM = "HmacSHA256" }
}
