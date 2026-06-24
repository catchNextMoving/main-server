package wcwdfu.weasel.search.config;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class SearchEngineProperties {

    private final String baseUrl;
    private final Duration timeout;

    public SearchEngineProperties(
        @Value("${app.search-engine.base-url}") String baseUrl,
        @Value("${app.search-engine.timeout-seconds}") long timeoutSeconds
    ) {
        this.baseUrl = baseUrl == null ? null : baseUrl.trim();
        this.timeout = Duration.ofSeconds(timeoutSeconds);
        validateReady();
    }

    public String baseUrl() {
        return baseUrl;
    }

    public Duration timeout() {
        return timeout;
    }

    private void validateReady() {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("Search engine base URL is not configured.");
        }
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalStateException("Search engine timeout must be positive.");
        }
    }
}
