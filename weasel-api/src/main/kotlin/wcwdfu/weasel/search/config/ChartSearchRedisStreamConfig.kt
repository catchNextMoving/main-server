package wcwdfu.weasel.search.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.connection.RedisConnectionFactory
import org.springframework.data.redis.listener.ChannelTopic
import org.springframework.data.redis.listener.RedisMessageListenerContainer
import wcwdfu.weasel.search.service.ChartSearchRedisEventSubscriber

@Configuration
class ChartSearchRedisStreamConfig {
    @Bean
    fun chartSearchRedisMessageListenerContainer(
        connectionFactory: RedisConnectionFactory,
        subscriber: ChartSearchRedisEventSubscriber,
        @Value("\${app.chart-search.stream.redis-channel:weasel:chart-search:events}") channel: String
    ): RedisMessageListenerContainer {
        val container = RedisMessageListenerContainer()
        container.setConnectionFactory(connectionFactory)
        container.addMessageListener(subscriber, ChannelTopic(channel))
        return container
    }
}
