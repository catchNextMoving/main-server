package wcwdfu.weasel.tradingjournal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Base64;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException;

class TradingCredentialCipherTest {

    private final TradingCredentialCipher cipher = new TradingCredentialCipher(
        Base64.getEncoder().encodeToString(new byte[32])
    );

    @Test
    void encryptsWithFreshIvAndDecrypts() {
        var first = cipher.encrypt("secret-value");
        var second = cipher.encrypt("secret-value");

        assertThat(first.iv()).isNotEqualTo(second.iv());
        assertThat(first.ciphertext()).isNotEqualTo(second.ciphertext());
        assertThat(cipher.decrypt(first.ciphertext(), first.iv())).isEqualTo("secret-value");
    }

    @Test
    void failsClosedWhenKeyIsMissing() {
        TradingCredentialCipher unavailable = new TradingCredentialCipher("");
        assertThatThrownBy(() -> unavailable.encrypt("secret"))
            .isInstanceOf(TradingJournalApiException.class)
            .extracting(exception -> ((TradingJournalApiException) exception).getCode())
            .isEqualTo("TRADING_ENCRYPTION_KEY_UNAVAILABLE");
    }

    @Test
    void rejectsTamperedCiphertext() {
        var encrypted = cipher.encrypt("secret");
        encrypted.ciphertext()[0] ^= 1;
        assertThatThrownBy(() -> cipher.decrypt(encrypted.ciphertext(), encrypted.iv()))
            .isInstanceOf(TradingJournalApiException.class)
            .extracting(exception -> ((TradingJournalApiException) exception).getCode())
            .isEqualTo("TRADING_CREDENTIAL_DECRYPTION_FAILED");
    }

    @Test
    void fingerprintContainsNoPlaintextApiKeyFragment() {
        String apiKey = "api-key-visible-suffix-ABCD";
        assertThat(cipher.fingerprint(apiKey))
            .doesNotContain("api-key")
            .doesNotContain("ABCD");
    }
}
