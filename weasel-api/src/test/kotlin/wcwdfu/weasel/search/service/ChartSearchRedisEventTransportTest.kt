package wcwdfu.weasel.search.service

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.data.redis.connection.Message
import org.springframework.data.redis.core.StringRedisTemplate
import wcwdfu.weasel.global.config.JacksonConfig
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent
import java.nio.charset.StandardCharsets

class ChartSearchRedisEventTransportTest {
    @Test
    fun publishedEnvelopeCanBeConsumedByAnotherApiInstance() {
        val channel = "weasel:test:chart-search:events"
        val redisTemplate: StringRedisTemplate = Mockito.mock<StringRedisTemplate>(StringRedisTemplate::class.java)
        val objectMapper = JacksonConfig().objectMapper()
        val receivingStreamService: ChartSearchStreamService? =
            Mockito.mock<ChartSearchStreamService>(ChartSearchStreamService::class.java)
        val publisher = ChartSearchRedisEventPublisher(
            redisTemplate,
            objectMapper!!,
            channel
        )
        val subscriber = ChartSearchRedisEventSubscriber(
            objectMapper,
            receivingStreamService!!
        )
        val event = ChartSearchStreamEvent(
            11L,
            22L,
            33L,
            44L,
            "RUNNING",
            "INPUT_PATTERN_READY",
            mutableMapOf("status" to "RUNNING", "inputPattern" to mapOf("extractionMethod" to "database_with_image_tail")),
            null
        )
        val envelope = ChartSearchRedisEventEnvelope(55L, 22L, event)
        val payloadCaptor = org.mockito.kotlin.argumentCaptor<String>()
        org.mockito.kotlin.whenever(
            redisTemplate.convertAndSend(
                org.mockito.kotlin.eq(channel),
                payloadCaptor.capture()
            )
        ).thenReturn(2L)

        Assertions.assertThat(publisher.publish(envelope)).isTrue()

        val message: Message = Mockito.mock<Message>(Message::class.java)
        org.mockito.kotlin.whenever(message.getBody())
            .thenReturn(payloadCaptor.lastValue.toByteArray(StandardCharsets.UTF_8))
        subscriber.onMessage(message, null)

        Mockito.verify<ChartSearchStreamService>(receivingStreamService).deliver(55L, 22L, event)
    }
}
