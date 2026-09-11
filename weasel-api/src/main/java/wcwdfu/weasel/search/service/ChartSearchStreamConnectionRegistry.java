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
import wcwdfu.weasel.search.config.ChartSearchStreamConnectionProperties;

@Component
public class ChartSearchStreamConnectionRegistry {

    private static final Logger log = LoggerFactory.getLogger(ChartSearchStreamConnectionRegistry.class);
    private static final String EVENT_ID_PREFIX = "sse:";
    private static final RedisScript<Long> SCRIPT = RedisScript.of(
        new ClassPathResource("redis/chart-search-stream-lease.lua"), Long.class
    );

    private final StringRedisTemplate redis;
    private final ChartSearchStreamConnectionProperties properties;

    public ChartSearchStreamConnectionRegistry(
        StringRedisTemplate redis,
        ChartSearchStreamConnectionProperties properties
    ) {
        this.redis = redis;
        this.properties = properties;
    }

    public Lease acquire(Long userId, String lastEventId) {
        Lease lease = new Lease(userId, connectionId(lastEventId), UUID.randomUUID());
        long retryMillis;
        try {
            retryMillis = execute("acquire", lease);
        } catch (DataAccessException exception) {
            log.warn("Cannot acquire SSE connection lease. userId={}", userId, exception);
            throw unavailable();
        }
        if (retryMillis > 0) {
            throw new ChatApiException(
                HttpStatus.TOO_MANY_REQUESTS,
                "ACCOUNT_SSE_CONNECTION_LIMIT_EXCEEDED",
                "Too many live search connections. Close another tab and try again.",
                Map.of(
                    "maxConnections", properties.maxConnections(),
                    "retryAfterSeconds", (retryMillis + 999) / 1000
                )
            );
        }
        return lease;
    }

    public boolean renew(Lease lease) {
        try {
            return execute("renew", lease) == 1;
        } catch (DataAccessException exception) {
            log.warn("Cannot renew SSE connection lease. userId={}", lease.userId(), exception);
            return false;
        }
    }

    public void release(Lease lease) {
        try {
            execute("release", lease);
        } catch (DataAccessException exception) {
            log.warn("Cannot release SSE connection lease; it will expire. userId={}", lease.userId(), exception);
        }
    }

    private long execute(String operation, Lease lease) {
        Long result = redis.execute(
            SCRIPT, List.of(properties.namespace() + ":{" + lease.userId() + "}"),
            operation, lease.connectionId().toString(), lease.ownerToken().toString(),
            String.valueOf(properties.maxConnections()), String.valueOf(properties.leaseMillis())
        );
        if (result == null) throw new DataAccessResourceFailureException("Redis returned no SSE lease result.");
        return result;
    }

    private UUID connectionId(String lastEventId) {
        if (lastEventId != null && lastEventId.startsWith(EVENT_ID_PREFIX) && lastEventId.length() == 40) {
            try {
                return UUID.fromString(lastEventId.substring(EVENT_ID_PREFIX.length()));
            } catch (IllegalArgumentException ignored) {
                // Older or malformed event IDs start a new subscription, subject to the same quota.
            }
        }
        return UUID.randomUUID();
    }

    private ChatApiException unavailable() {
        return new ChatApiException(
            HttpStatus.SERVICE_UNAVAILABLE,
            "SSE_CONNECTION_REGISTRY_UNAVAILABLE",
            "Live search updates are temporarily unavailable.",
            Map.of("retryAfterSeconds", 3L)
        );
    }

    public record Lease(Long userId, UUID connectionId, UUID ownerToken) {
        public String eventId() { return EVENT_ID_PREFIX + connectionId; }
    }
}
