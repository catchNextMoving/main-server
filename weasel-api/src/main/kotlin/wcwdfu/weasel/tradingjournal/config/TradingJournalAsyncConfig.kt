package wcwdfu.weasel.tradingjournal.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.DependsOn
import org.springframework.core.task.TaskExecutor
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

@Configuration
class TradingJournalAsyncConfig {
    @Bean("tradingJournalTaskExecutor")
    @DependsOn("tradingJournalJobRepository", "tradingJournalExecution")
    fun tradingJournalTaskExecutor(
        @Value("\${app.trading-journal.shutdown-await-seconds:25}") shutdownAwaitSeconds: Int
    ): TaskExecutor {
        require(shutdownAwaitSeconds >= 0) { "Shutdown await time must not be negative." }
        val executor = ThreadPoolTaskExecutor()
        executor.setCorePoolSize(1)
        executor.setMaxPoolSize(1)
        executor.setQueueCapacity(0)
        executor.setThreadNamePrefix("trading-journal-")
        executor.setWaitForTasksToCompleteOnShutdown(true)
        executor.setAwaitTerminationSeconds(shutdownAwaitSeconds)
        executor.initialize()
        return executor
    }
}
