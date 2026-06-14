package wcwdfu.weasel.payment.infra;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import wcwdfu.weasel.payment.config.PortOneWebhookProperties;

@Component
public class StandardWebhookVerifier {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final String SIGNATURE_PREFIX = "v1,";
    private static final String SECRET_PREFIX = "whsec_";

    private final PortOneWebhookProperties properties;
    private final Clock clock;

    @Autowired
    public StandardWebhookVerifier(PortOneWebhookProperties properties) {
        this(properties, Clock.systemUTC());
    }

    StandardWebhookVerifier(PortOneWebhookProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public VerifiedWebhook verify(String rawPayload, HttpHeaders headers) {
        properties.validateReady();
        if (rawPayload == null) {
            throw invalid("Webhook payload is required.");
        }

        String webhookId = requiredHeader(headers, "webhook-id");
        String timestampText = requiredHeader(headers, "webhook-timestamp");
        String signatureHeader = requiredHeader(headers, "webhook-signature");
        validateMetadata(webhookId, timestampText);

        byte[] expectedSignature = sign(webhookId, timestampText, rawPayload);
        for (String signature : signatureHeader.split("\\s+")) {
            if (signature.startsWith(SIGNATURE_PREFIX)) {
                byte[] actualSignature = decodeBase64(signature.substring(SIGNATURE_PREFIX.length()));
                if (MessageDigestSupport.constantTimeEquals(expectedSignature, actualSignature)) {
                    return new VerifiedWebhook(webhookId);
                }
            }
        }
        throw invalid("Webhook signature verification failed.");
    }

    private void validateMetadata(String webhookId, String timestampText) {
        if (webhookId.contains(".") || timestampText.contains(".")) {
            throw invalid("Invalid webhook metadata.");
        }
        long timestampSeconds;
        try {
            timestampSeconds = Long.parseLong(timestampText);
        } catch (NumberFormatException exception) {
            throw invalid("Invalid webhook timestamp.");
        }

        Instant timestamp = Instant.ofEpochSecond(timestampSeconds);
        Duration age = Duration.between(timestamp, Instant.now(clock)).abs();
        if (age.compareTo(properties.timestampTolerance()) > 0) {
            throw invalid("Webhook timestamp is outside tolerance.");
        }
    }

    private byte[] sign(String webhookId, String timestampText, String rawPayload) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secretBytes(), HMAC_ALGORITHM));
            String signedContent = webhookId + "." + timestampText + "." + rawPayload;
            return mac.doFinal(signedContent.getBytes(StandardCharsets.UTF_8));
        } catch (Exception exception) {
            throw invalid("Failed to verify webhook signature.");
        }
    }

    private byte[] secretBytes() {
        String secret = properties.webhookSecret();
        if (secret.startsWith(SECRET_PREFIX)) {
            return decodeBase64(secret.substring(SECRET_PREFIX.length()));
        }
        return secret.getBytes(StandardCharsets.UTF_8);
    }

    private byte[] decodeBase64(String value) {
        try {
            return Base64.getDecoder().decode(value);
        } catch (IllegalArgumentException exception) {
            throw invalid("Invalid webhook signature encoding.");
        }
    }

    private String requiredHeader(HttpHeaders headers, String name) {
        String value = headers.getFirst(name);
        if (value == null || value.isBlank()) {
            throw invalid("Missing webhook header: " + name);
        }
        return value;
    }

    private ResponseStatusException invalid(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }

    private static final class MessageDigestSupport {

        private MessageDigestSupport() {
        }

        static boolean constantTimeEquals(byte[] expected, byte[] actual) {
            if (expected == null || actual == null) {
                return false;
            }
            if (expected.length != actual.length) {
                return false;
            }
            int diff = 0;
            for (int index = 0; index < expected.length; index++) {
                diff |= expected[index] ^ actual[index];
            }
            return diff == 0;
        }
    }
}
