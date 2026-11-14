package wcwdfu.weasel.batch.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.ObjectMapper

@Configuration
class BatchJsonConfig {
    @Bean
    fun objectMapper(): ObjectMapper { return ObjectMapper() }
}
