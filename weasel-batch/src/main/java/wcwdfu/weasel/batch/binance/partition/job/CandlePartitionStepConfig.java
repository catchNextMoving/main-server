package wcwdfu.weasel.batch.binance.partition.job;

import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.ENSURED_MONTH_COUNT;

import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionEnsureRequest;
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager;

@Configuration
public class CandlePartitionStepConfig {

    @Bean
    Step ensureCandlePartitionsStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        KlineCandlePartitionManager partitionManager
    ) {
        return new StepBuilder("ensureCandlePartitionsStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                KlineCandlePartitionEnsureRequest request = KlineCandlePartitionEnsureRequest.from(environment);
                int ensuredMonthCount = partitionManager.ensureMonthlyPartitions(
                    request.startMonth(),
                    request.endMonth()
                );
                contribution.getStepExecution().getExecutionContext()
                    .putInt(ENSURED_MONTH_COUNT, ensuredMonthCount);
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
