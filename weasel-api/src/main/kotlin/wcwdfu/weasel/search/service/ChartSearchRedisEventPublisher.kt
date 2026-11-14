package wcwdfu.weasel.search.service

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component
import tools.jackson.databind.ObjectMapper

@Component
class ChartSearchRedisEventPublisher(
    private val redisTemplate: StringRedisTemplate,
    private val objectMapper: ObjectMapper,
    @param:Value("\${app.chart-search.stream.redis-channel:weasel:chart-search:events}") private val channel: String?
) {
    fun publish(envelope: ChartSearchRedisEventEnvelope): Boolean {
        try {
            val payload = objectMapper.writeValueAsString(envelope)
            val receivers = redisTemplate.convertAndSend(channel, payload)
            return receivers != null && receivers > 0
        } catch (exception: RuntimeException) {
            log.warn(
                "Failed to publish chart search SSE event to Redis. requestId={}, threadId={}",
                envelope.event!!.requestId,
                envelope.threadId,
                exception
            )
            return false
        }
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(ChartSearchRedisEventPublisher::class.java) }
}
