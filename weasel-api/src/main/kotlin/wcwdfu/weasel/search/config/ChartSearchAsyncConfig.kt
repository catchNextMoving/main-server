package wcwdfu.weasel.search.config

import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.task.TaskExecutor
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor

@Configuration
class ChartSearchAsyncConfig {
    @Bean
    fun chartSearchTaskExecutor(
        @Value("\${app.chart-search.worker-count:4}") workerCount: Int,
        @Value("\${app.chart-search.queue-capacity:16}") queueCapacity: Int,
        @Value("\${app.chart-search.shutdown-await-seconds:20}") shutdownAwaitSeconds: Int
    ): TaskExecutor {
        require(workerCount >= 1) { "Chart search worker count must be positive." }
        require(queueCapacity >= 0) { "Chart search queue capacity must not be negative." }
        require(shutdownAwaitSeconds >= 0) { "Chart search shutdown await time must not be negative." }
        val executor = ThreadPoolTaskExecutor()
        executor.setThreadNamePrefix("chart-search-")
        executor.setCorePoolSize(workerCount)
        executor.setMaxPoolSize(workerCount)
        executor.setQueueCapacity(queueCapacity)
        executor.setWaitForTasksToCompleteOnShutdown(true)
        executor.setAwaitTerminationSeconds(shutdownAwaitSeconds)
        executor.initialize()
        return executor
    }
}
