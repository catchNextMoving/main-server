package wcwdfu.weasel.batch.binance.importing.job;

import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

@Configuration
public class BinanceImportJobConfig {

    @Bean
    Job discoverMonthlyKlineJob(
        JobRepository jobRepository,
        @Qualifier("discoverMonthlyKlineStep") Step discoverMonthlyKlineStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.DISCOVER_MONTHLY_JOB, jobRepository)
            .start(discoverMonthlyKlineStep)
            .build();
    }

    @Bean
    Job ingestPendingKlineJob(
        JobRepository jobRepository,
        @Qualifier("ingestPendingKlineStep") Step ingestPendingKlineStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.INGEST_PENDING_JOB, jobRepository)
            .start(ingestPendingKlineStep)
            .build();
    }

    @Bean
    Job ingestSingleKlineFileJob(
        JobRepository jobRepository,
        @Qualifier("ingestSingleKlineFileStep") Step ingestSingleKlineFileStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.INGEST_SINGLE_JOB, jobRepository)
            .start(ingestSingleKlineFileStep)
            .build();
    }

    @Bean
    Job discoverAndIngestKlineJob(
        JobRepository jobRepository,
        @Qualifier("discoverMonthlyKlineStep") Step discoverMonthlyKlineStep,
        @Qualifier("ingestPendingKlineStep") Step ingestPendingKlineStep
    ) {
        return new JobBuilder(BinanceBatchObservationContract.DISCOVER_AND_INGEST_JOB, jobRepository)
            .start(discoverMonthlyKlineStep)
            .next(ingestPendingKlineStep)
            .build();
    }
}
