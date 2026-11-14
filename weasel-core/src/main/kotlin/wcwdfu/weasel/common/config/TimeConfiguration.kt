package wcwdfu.weasel.common.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Clock

@Configuration
class TimeConfiguration {
    @Bean
    fun systemClock(): Clock? { return Clock.systemUTC() }
}
