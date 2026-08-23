package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.core.StringRedisTemplate;
import tools.jackson.databind.ObjectMapper;
import wcwdfu.weasel.global.config.JacksonConfig;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;

class ChartSearchRedisEventTransportTest {

    @Test
    void publishedEnvelopeCanBeConsumedByAnotherApiInstance() {
        String channel = "weasel:test:chart-search:events";
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ObjectMapper objectMapper = new JacksonConfig().objectMapper();
        ChartSearchStreamService receivingStreamService = mock(ChartSearchStreamService.class);
        ChartSearchRedisEventPublisher publisher = new ChartSearchRedisEventPublisher(
            redisTemplate,
            objectMapper,
            channel
        );
        ChartSearchRedisEventSubscriber subscriber = new ChartSearchRedisEventSubscriber(
            objectMapper,
            receivingStreamService
        );
        ChartSearchStreamEvent event = new ChartSearchStreamEvent(
            11L,
            22L,
            33L,
            44L,
            "RUNNING",
            "SEARCHING",
            Map.of("status", "RUNNING"),
            null
        );
        ChartSearchRedisEventEnvelope envelope = new ChartSearchRedisEventEnvelope(55L, 22L, event);
        ArgumentCaptor<String> payloadCaptor = ArgumentCaptor.forClass(String.class);
        when(redisTemplate.convertAndSend(eq(channel), payloadCaptor.capture())).thenReturn(2L);

        assertThat(publisher.publish(envelope)).isTrue();

        Message message = mock(Message.class);
        when(message.getBody()).thenReturn(payloadCaptor.getValue().getBytes(StandardCharsets.UTF_8));
        subscriber.onMessage(message, null);

        verify(receivingStreamService).deliver(55L, 22L, event);
    }
}
