package wcwdfu.weasel.tradingjournal.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.DependsOn;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
public class TradingJournalAsyncConfig {

    @Bean("tradingJournalTaskExecutor")
    @DependsOn({"tradingJournalJobRepository", "tradingJournalExecution"})
    TaskExecutor tradingJournalTaskExecutor(
        @Value("${app.trading-journal.shutdown-await-seconds:25}") int shutdownAwaitSeconds) {
        if (shutdownAwaitSeconds < 0) throw new IllegalArgumentException("Shutdown await time must not be negative.");
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("trading-journal-");
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(shutdownAwaitSeconds);
        executor.initialize();
        return executor;
    }
}
