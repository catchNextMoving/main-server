package wcwdfu.weasel.tradingjournal.security

import java.util.Base64

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException
import java.util.*

class TradingCredentialCipherTest {
    private val cipher = TradingCredentialCipher(
        Base64.getEncoder().encodeToString(ByteArray(32))
    )

    @Test
    fun encryptsWithFreshIvAndDecrypts() {
        val first = cipher.encrypt("secret-value")
        val second = cipher.encrypt("secret-value")

        Assertions.assertThat(first.iv).isNotEqualTo(second.iv)
        Assertions.assertThat(first.ciphertext).isNotEqualTo(second.ciphertext)
        Assertions.assertThat(cipher.decrypt(first.ciphertext!!, first.iv!!)).isEqualTo("secret-value")
    }

    @Test
    fun failsClosedWhenKeyIsMissing() {
        val unavailable = TradingCredentialCipher("")
        Assertions.assertThatThrownBy(ThrowingCallable { unavailable.encrypt("secret") })
            .isInstanceOf(TradingJournalApiException::class.java)
            .extracting<String?> { exception: Throwable -> (exception as TradingJournalApiException).code }
            .isEqualTo("TRADING_ENCRYPTION_KEY_UNAVAILABLE")
    }

    @Test
    fun rejectsTamperedCiphertext() {
        val encrypted = cipher.encrypt("secret")
        encrypted.ciphertext!![0] = (encrypted.ciphertext[0].toInt() xor 1).toByte()
        Assertions.assertThatThrownBy(ThrowingCallable { cipher.decrypt(encrypted.ciphertext, encrypted.iv!!) })
            .isInstanceOf(TradingJournalApiException::class.java)
            .extracting<String?> { exception: Throwable -> (exception as TradingJournalApiException).code }
            .isEqualTo("TRADING_CREDENTIAL_DECRYPTION_FAILED")
    }

    @Test
    fun fingerprintContainsNoPlaintextApiKeyFragment() {
        val apiKey = "api-key-visible-suffix-ABCD"
        Assertions.assertThat(cipher.fingerprint(apiKey))
            .doesNotContain("api-key")
            .doesNotContain("ABCD")
    }
}
