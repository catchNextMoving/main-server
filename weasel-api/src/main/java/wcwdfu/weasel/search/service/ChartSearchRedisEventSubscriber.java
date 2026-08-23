package wcwdfu.weasel.search.service;

import java.nio.charset.StandardCharsets;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

@Component
public class ChartSearchRedisEventSubscriber implements MessageListener {
    private static final Logger log = LoggerFactory.getLogger(ChartSearchRedisEventSubscriber.class);

    private final ObjectMapper objectMapper;
    private final ChartSearchStreamService streamService;

    public ChartSearchRedisEventSubscriber(
        ObjectMapper objectMapper,
        ChartSearchStreamService streamService
    ) {
        this.objectMapper = objectMapper;
        this.streamService = streamService;
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        try {
            ChartSearchRedisEventEnvelope envelope = objectMapper.readValue(
                new String(message.getBody(), StandardCharsets.UTF_8),
                ChartSearchRedisEventEnvelope.class
            );
            streamService.deliver(envelope.userId(), envelope.threadId(), envelope.event());
        } catch (RuntimeException exception) {
            log.error("Failed to consume chart search SSE event from Redis.", exception);
        }
    }
}
