package wcwdfu.weasel.batch.binance.importing.job;

import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.CREATED_FILE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.EXISTING_FILE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.SCANNED_FILE_COUNT;

import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.importing.discovery.BinanceMonthlyDiscoveryRequest;
import wcwdfu.weasel.batch.binance.importing.discovery.BinanceMonthlyDiscoveryResult;
import wcwdfu.weasel.batch.binance.importing.discovery.BinanceMonthlyDiscoveryService;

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
                context.putInt(SCANNED_FILE_COUNT, result.scannedFileCount());
                context.putInt(CREATED_FILE_COUNT, result.createdFileCount());
                context.putInt(EXISTING_FILE_COUNT, result.existingFileCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
