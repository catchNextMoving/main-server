package wcwdfu.weasel.batch.binance.job;

import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.discovery.BinanceMonthlyDiscoveryService;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceMonthlyDiscoveryResult;

@Configuration
public class BinanceKlineDiscoveryStepConfig {

    @Bean
    Step discoverMonthlyKlineStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        BinanceMonthlyDiscoveryService monthlyDiscoveryService
    ) {
        return new StepBuilder("discoverMonthlyKlineStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                BinanceMonthlyDiscoveryResult result = monthlyDiscoveryService.discover(
                    BinanceMonthlyDiscoveryRequest.from(environment)
                );
                var context = contribution.getStepExecution().getExecutionContext();
                context.putInt("scannedFileCount", result.scannedFileCount());
                context.putInt("createdFileCount", result.createdFileCount());
                context.putInt("existingFileCount", result.existingFileCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
