package wcwdfu.weasel.search.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
@EnableScheduling
public class ChartSearchAsyncConfig {

    @Bean
    public TaskExecutor chartSearchTaskExecutor(
        @Value("${app.chart-search.shutdown-await-seconds:20}") int shutdownAwaitSeconds
    ) {
        if (shutdownAwaitSeconds < 0) {
            throw new IllegalArgumentException("Chart search shutdown await time must not be negative.");
        }
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("chart-search-");
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(100);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(shutdownAwaitSeconds);
        executor.initialize();
        return executor;
    }
}
