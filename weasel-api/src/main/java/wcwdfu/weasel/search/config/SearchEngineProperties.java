package wcwdfu.weasel.search.config;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class SearchEngineProperties {

    private final String baseUrl;
    private final Duration connectTimeout;
    private final Duration readTimeout;

    public SearchEngineProperties(
        @Value("${app.search-engine.base-url}") String baseUrl,
        @Value("${app.search-engine.connect-timeout-seconds:5}") long connectTimeoutSeconds,
        @Value("${app.search-engine.timeout-seconds}") long timeoutSeconds
    ) {
        this.baseUrl = baseUrl == null ? null : baseUrl.trim();
        this.connectTimeout = Duration.ofSeconds(connectTimeoutSeconds);
        this.readTimeout = Duration.ofSeconds(timeoutSeconds);
        validateReady();
    }

    public String baseUrl() {
        return baseUrl;
    }

    public Duration connectTimeout() {
        return connectTimeout;
    }

    public Duration readTimeout() {
        return readTimeout;
    }

    private void validateReady() {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalStateException("Search engine base URL is not configured.");
        }
        if (connectTimeout.isZero() || connectTimeout.isNegative())
            throw new IllegalStateException("Search engine connect timeout must be positive.");
        if (readTimeout.isZero() || readTimeout.isNegative())
            throw new IllegalStateException("Search engine read timeout must be positive.");
    }
}
