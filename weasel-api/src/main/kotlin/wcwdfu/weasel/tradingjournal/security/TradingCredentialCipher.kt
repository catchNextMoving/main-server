package wcwdfu.weasel.tradingjournal.security

import java.util.Base64

import org.springframework.beans.factory.annotation.Value
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.*
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Component
class TradingCredentialCipher(@param:Value("\${app.trading-journal.encryption-key:}") private val encodedKey: String?) {
    private val secureRandom = SecureRandom()

    fun encrypt(plaintext: String): EncryptedValue {
        val key = requireKey()
        val iv = ByteArray(IV_BYTES)
        secureRandom.nextBytes(iv)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
            return EncryptedValue(cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8)), iv)
        } catch (exception: GeneralSecurityException) {
            throw unavailable("TRADING_CREDENTIAL_ENCRYPTION_FAILED", exception)
        }
    }

    fun decrypt(ciphertext: ByteArray, iv: ByteArray): String {
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, requireKey(), GCMParameterSpec(TAG_BITS, iv))
            return String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8)
        } catch (exception: GeneralSecurityException) {
            throw unavailable("TRADING_CREDENTIAL_DECRYPTION_FAILED", exception)
        } catch (exception: IllegalArgumentException) {
            throw unavailable("TRADING_CREDENTIAL_DECRYPTION_FAILED", exception)
        }
    }

    fun fingerprint(apiKey: String): String? {
        try {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(apiKey.toByteArray(StandardCharsets.UTF_8))
            return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(digest.copyOf(9))
        } catch (exception: GeneralSecurityException) {
            throw unavailable("TRADING_CREDENTIAL_FINGERPRINT_FAILED", exception)
        }
    }

    private fun requireKey(): SecretKeySpec {
        try {
            val key = Base64.getDecoder().decode(encodedKey)
            require(key.size == 32) { "Encryption key must contain 32 bytes." }
            return SecretKeySpec(key, "AES")
        } catch (exception: IllegalArgumentException) {
            throw unavailable("TRADING_ENCRYPTION_KEY_UNAVAILABLE", exception)
        }
    }

    private fun unavailable(code: String?, cause: Exception?): TradingJournalApiException {
        return TradingJournalApiException(
            HttpStatus.SERVICE_UNAVAILABLE,
            code,
            "Trading journal credential protection is unavailable.",
            java.util.Map.of<String, Any?>(),
            cause
        )
    }

    @kotlin.jvm.JvmRecord
    data class EncryptedValue(val ciphertext: ByteArray?, val iv: ByteArray?)
    companion object {
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128
    }
}
