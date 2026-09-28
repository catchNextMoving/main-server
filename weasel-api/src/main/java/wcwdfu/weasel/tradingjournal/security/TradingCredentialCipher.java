package wcwdfu.weasel.tradingjournal.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.tradingjournal.service.TradingJournalApiException;

@Component
public class TradingCredentialCipher {

    private static final int IV_BYTES = 12;
    private static final int TAG_BITS = 128;
    private final String encodedKey;
    private final SecureRandom secureRandom = new SecureRandom();

    public TradingCredentialCipher(@Value("${app.trading-journal.encryption-key:}") String encodedKey) {
        this.encodedKey = encodedKey;
    }

    public EncryptedValue encrypt(String plaintext) {
        SecretKeySpec key = requireKey();
        byte[] iv = new byte[IV_BYTES];
        secureRandom.nextBytes(iv);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
            return new EncryptedValue(cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8)), iv);
        } catch (GeneralSecurityException exception) {
            throw unavailable("TRADING_CREDENTIAL_ENCRYPTION_FAILED", exception);
        }
    }

    public String decrypt(byte[] ciphertext, byte[] iv) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, requireKey(), new GCMParameterSpec(TAG_BITS, iv));
            return new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException exception) {
            throw unavailable("TRADING_CREDENTIAL_DECRYPTION_FAILED", exception);
        }
    }

    public String fingerprint(String apiKey) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(apiKey.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(Arrays.copyOf(digest, 9));
        } catch (GeneralSecurityException exception) {
            throw unavailable("TRADING_CREDENTIAL_FINGERPRINT_FAILED", exception);
        }
    }

    private SecretKeySpec requireKey() {
        try {
            byte[] key = Base64.getDecoder().decode(encodedKey);
            if (key.length != 32) throw new IllegalArgumentException("Encryption key must contain 32 bytes.");
            return new SecretKeySpec(key, "AES");
        } catch (IllegalArgumentException exception) {
            throw unavailable("TRADING_ENCRYPTION_KEY_UNAVAILABLE", exception);
        }
    }

    private TradingJournalApiException unavailable(String code, Exception cause) {
        return new TradingJournalApiException(
            org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
            code,
            "Trading journal credential protection is unavailable.",
            java.util.Map.of(),
            cause
        );
    }

    public record EncryptedValue(byte[] ciphertext, byte[] iv) {
    }
}
