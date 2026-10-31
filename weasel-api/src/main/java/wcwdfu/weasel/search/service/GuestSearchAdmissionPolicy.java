package wcwdfu.weasel.search.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.config.GuestSearchProperties;

@Component
public class GuestSearchAdmissionPolicy {
    private static final Logger log = LoggerFactory.getLogger(GuestSearchAdmissionPolicy.class);
    private static final RedisScript<List> SCRIPT = RedisScript.of(new ClassPathResource("redis/guest-search-admission.lua"), List.class);
    private final StringRedisTemplate redis;
    private final GuestSearchProperties properties;

    public GuestSearchAdmissionPolicy(StringRedisTemplate redis, GuestSearchProperties properties) {
        this.redis = redis;
        this.properties = properties;
    }

    public Permit acquire(GuestSearchIdentity.Identity identity) {
        Permit permit = new Permit("guest-" + UUID.randomUUID(), identity);
        List<?> result;
        try {
            result = execute("acquire", permit);
        } catch (DataAccessException exception) {
            throw new ChatApiException(HttpStatus.SERVICE_UNAVAILABLE, "GUEST_SEARCH_LIMITER_UNAVAILABLE",
                "Guest search is temporarily unavailable.", Map.of("retryAfterSeconds", 3));
        }
        int code = ((Number) result.get(0)).intValue();
        long retry = Math.max(1, (((Number) result.get(1)).longValue() + 999) / 1000);
        if (code == 1) {
            throw new ChatApiException(HttpStatus.TOO_MANY_REQUESTS, "GUEST_SEARCH_RATE_LIMIT_EXCEEDED",
                "Guest search request limit exceeded.", Map.of("retryAfterSeconds", retry,
                    "windowSeconds", properties.windowSeconds(), "cookieMaxRequests", properties.cookieMaxRequests(),
                    "ipMaxRequests", properties.ipMaxRequests()));
        }
        if (code == 2) {
            throw new ChatApiException(HttpStatus.TOO_MANY_REQUESTS, "GUEST_SEARCH_ALREADY_RUNNING",
                "A guest search is already running.", Map.of("retryAfterSeconds", retry));
        }
        if (code == 3) {
            throw new ChatApiException(HttpStatus.SERVICE_UNAVAILABLE, "SEARCH_CAPACITY_EXCEEDED",
                "Search capacity is temporarily full.", Map.of("retryAfterSeconds", Math.min(retry, 5)));
        }
        if (code != 0) throw new IllegalStateException("Unexpected guest admission response.");
        return permit;
    }

    public void finish(Permit permit, boolean refund) {
        try {
            execute(refund ? "refund" : "release", permit);
        } catch (DataAccessException exception) {
            log.warn("Guest search admission cleanup failed; keys will expire. requestId={}", permit.requestId(), exception);
        }
    }

    private List<?> execute(String operation, Permit permit) {
        List<?> result = redis.execute(SCRIPT, keys(permit.identity()), operation, permit.requestId(),
            String.valueOf(properties.cookieMaxRequests()), String.valueOf(properties.ipMaxRequests()),
            String.valueOf(properties.windowSeconds() * 1000), String.valueOf(properties.leaseMillis()),
            String.valueOf(properties.maxConcurrent()));
        if (result == null || result.size() != 2) throw new DataAccessResourceFailureException("Invalid guest admission response.");
        return result;
    }

    List<String> keys(GuestSearchIdentity.Identity identity) {
        String prefix = properties.namespace() + ":{guest-search}:";
        return List.of(prefix + "cookie:" + identity.cookieId(), prefix + "ip:" + identity.ipHash(),
            prefix + "active:" + identity.cookieId(), prefix + "active");
    }

    public record Permit(String requestId, GuestSearchIdentity.Identity identity) { }
}
