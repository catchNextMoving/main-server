package wcwdfu.weasel.search.config;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ChartSearchRateLimitProperties {

    private final int maxRequests;
    private final Duration window;

    public ChartSearchRateLimitProperties(
        @Value("${app.chart-search.rate-limit.user-max-requests:20}") int maxRequests,
        @Value("${app.chart-search.rate-limit.window-seconds:3600}") long windowSeconds
    ) {
        if (maxRequests < 1) throw new IllegalArgumentException("Chart search rate limit must be positive.");
        if (windowSeconds < 1) throw new IllegalArgumentException("Chart search rate limit window must be positive.");
        this.maxRequests = maxRequests;
        this.window = Duration.ofSeconds(windowSeconds);
    }

    public int maxRequests() { return maxRequests; }

    public Duration window() { return window; }
}
