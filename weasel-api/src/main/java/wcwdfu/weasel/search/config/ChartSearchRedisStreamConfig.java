package wcwdfu.weasel.search.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import wcwdfu.weasel.search.service.ChartSearchRedisEventSubscriber;

@Configuration
public class ChartSearchRedisStreamConfig {

    @Bean
    RedisMessageListenerContainer chartSearchRedisMessageListenerContainer(
        RedisConnectionFactory connectionFactory,
        ChartSearchRedisEventSubscriber subscriber,
        @Value("${app.chart-search.stream.redis-channel:weasel:chart-search:events}") String channel
    ) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(subscriber, new ChannelTopic(channel));
        return container;
    }
}
