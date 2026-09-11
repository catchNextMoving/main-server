package wcwdfu.weasel.search.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class ChartSearchAsyncConfig {

    @Bean
    public TaskExecutor chartSearchTaskExecutor(
        @Value("${app.chart-search.worker-count:4}") int workerCount,
        @Value("${app.chart-search.queue-capacity:16}") int queueCapacity,
        @Value("${app.chart-search.shutdown-await-seconds:20}") int shutdownAwaitSeconds
    ) {
        if (workerCount < 1) {
            throw new IllegalArgumentException("Chart search worker count must be positive.");
        }
        if (queueCapacity < 0) {
            throw new IllegalArgumentException("Chart search queue capacity must not be negative.");
        }
        if (shutdownAwaitSeconds < 0) {
            throw new IllegalArgumentException("Chart search shutdown await time must not be negative.");
        }
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("chart-search-");
        executor.setCorePoolSize(workerCount);
        executor.setMaxPoolSize(workerCount);
        executor.setQueueCapacity(queueCapacity);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(shutdownAwaitSeconds);
        executor.initialize();
        return executor;
    }
}
