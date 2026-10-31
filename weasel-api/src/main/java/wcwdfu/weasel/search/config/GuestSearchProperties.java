package wcwdfu.weasel.search.config;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public record GuestSearchProperties(
    @Value("${app.chart-search.guest.cookie-max-requests:10}") int cookieMaxRequests,
    @Value("${app.chart-search.guest.ip-max-requests:10}") int ipMaxRequests,
    @Value("${app.chart-search.guest.window-seconds:3600}") long windowSeconds,
    @Value("${app.chart-search.guest.max-concurrent:2}") int maxConcurrent,
    @Value("${app.chart-search.guest.timeout-seconds:120}") long timeoutSeconds,
    @Value("${app.chart-search.guest.namespace:weasel:guest-search}") String namespace,
    @Value("${app.chart-search.guest.trusted-proxies:}") String trustedProxies,
    @Value("${server.servlet.session.cookie.secure:true}") boolean secureCookie,
    @Value("${app.chat.attachment-storage.max-image-bytes:8388608}") long maxImageBytes,
    @Value("${app.chat.attachment-storage.max-pixel-count:16000000}") long maxPixelCount
) {
    public GuestSearchProperties {
        if (cookieMaxRequests < 1 || ipMaxRequests < 1 || windowSeconds < 1 || windowSeconds > 86400) {
            throw new IllegalArgumentException("Guest search limits must be positive; window must not exceed one day.");
        }
        if (maxConcurrent < 1 || timeoutSeconds < 1 || timeoutSeconds > 300) {
            throw new IllegalArgumentException("Guest search capacity must be positive; timeout must be at most 300 seconds.");
        }
        if (maxImageBytes < 1 || maxImageBytes >= Integer.MAX_VALUE || maxPixelCount < 1) {
            throw new IllegalArgumentException("Guest image limits must be positive.");
        }
        if (namespace == null || !namespace.matches("[a-zA-Z0-9:_-]+")) {
            throw new IllegalArgumentException("Guest search Redis namespace is invalid.");
        }
        trustedProxies = trustedProxies == null ? "" : trustedProxies;
    }

    public Duration timeout() { return Duration.ofSeconds(timeoutSeconds); }

    public long leaseMillis() { return (timeoutSeconds + 30) * 1000; }

    public List<String> trustedProxyCidrs() {
        return Arrays.stream(trustedProxies.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }
}
