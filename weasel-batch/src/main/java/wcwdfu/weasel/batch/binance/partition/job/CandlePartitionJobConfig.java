package wcwdfu.weasel.batch.binance.partition.job;

import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

@Configuration
public class CandlePartitionJobConfig {

    @Bean
    Job ensureCandlePartitionsJob(
        JobRepository jobRepository,
        @Qualifier("ensureCandlePartitionsStep") Step ensureCandlePartitionsStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.ENSURE_CANDLE_PARTITIONS_JOB, jobRepository)
            .start(ensureCandlePartitionsStep)
            .build();
    }
}
