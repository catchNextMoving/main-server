package wcwdfu.weasel.payment.config;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class PortOneWebhookProperties {

    private static final Duration DEFAULT_TOLERANCE = Duration.ofMinutes(5);

    private final String webhookSecret;
    private final Duration timestampTolerance;

    public PortOneWebhookProperties(@Value("${portone.webhook.secret:}") String webhookSecret) {
        this.webhookSecret = webhookSecret;
        this.timestampTolerance = DEFAULT_TOLERANCE;
    }

    public String webhookSecret() {
        return webhookSecret;
    }

    public Duration timestampTolerance() {
        return timestampTolerance;
    }

    public void validateReady() {
        if (webhookSecret.isBlank()) {
            throw new IllegalStateException("PortOne webhook secret is not configured.");
        }
    }
}
