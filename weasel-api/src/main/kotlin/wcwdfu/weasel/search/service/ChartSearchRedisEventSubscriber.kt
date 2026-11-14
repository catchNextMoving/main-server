package wcwdfu.weasel.search.service

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.data.redis.connection.Message
import org.springframework.data.redis.connection.MessageListener
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper
import java.nio.charset.StandardCharsets

@Component
class ChartSearchRedisEventSubscriber(
    private val objectMapper: ObjectMapper,
    private val streamService: ChartSearchStreamService
) : MessageListener {
    override fun onMessage(message: Message, pattern: ByteArray?) {
        try {
            val envelope: ChartSearchRedisEventEnvelope = objectMapper.readValue<ChartSearchRedisEventEnvelope?>(
                String(message.getBody(), StandardCharsets.UTF_8),
                ChartSearchRedisEventEnvelope::class.java
            )
            streamService.deliver(envelope.userId, envelope.threadId, envelope.event!!)
        } catch (exception: RuntimeException) {
            log.error("Failed to consume chart search SSE event from Redis.", exception)
        }
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(ChartSearchRedisEventSubscriber::class.java) }
}
