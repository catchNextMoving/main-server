package wcwdfu.weasel.search.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class ChartSearchRedisEventPublisher {
    private static final Logger log = LoggerFactory.getLogger(ChartSearchRedisEventPublisher.class);

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final String channel;

    public ChartSearchRedisEventPublisher(
        StringRedisTemplate redisTemplate,
        ObjectMapper objectMapper,
        @Value("${app.chart-search.stream.redis-channel:weasel:chart-search:events}") String channel
    ) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.channel = channel;
    }

    public boolean publish(ChartSearchRedisEventEnvelope envelope) {
        try {
            String payload = objectMapper.writeValueAsString(envelope);
            Long receivers = redisTemplate.convertAndSend(channel, payload);
            return receivers != null && receivers > 0;
        } catch (RuntimeException exception) {
            log.warn(
                "Failed to publish chart search SSE event to Redis. requestId={}, threadId={}",
                envelope.event().requestId(),
                envelope.threadId(),
                exception
            );
            return false;
        }
    }
}
