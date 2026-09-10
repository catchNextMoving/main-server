package wcwdfu.weasel.batch.binance.daily.job;

import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

@Configuration
public class DailyMarketDataJobConfig {

    @Bean
    Job runDailyMarketDataPipelineJob(
        JobRepository jobRepository,
        @Qualifier("prepareDailyMarketDataPipelineStep") Step prepareDailyMarketDataPipelineStep,
        @Qualifier("coordinateDailyMarketDataPipelinesStep") Step coordinateDailyMarketDataPipelinesStep,
        DailyBatchExecutionListener executionListener
    ) {
        return new JobBuilder(BinanceBatchObservationContract.RUN_DAILY_PIPELINE_JOB, jobRepository)
            .listener(executionListener)
            .start(prepareDailyMarketDataPipelineStep)
            .next(coordinateDailyMarketDataPipelinesStep)
            .build();
    }

    @Bean
    Job runManualDailyMarketDataPipelineJob(
        JobRepository jobRepository,
        @Qualifier("runManualDailyMarketDataPipelineStep") Step runManualDailyMarketDataPipelineStep,
        ManualDailyBatchExecutionListener executionListener
    ) {
        return new JobBuilder(BinanceBatchObservationContract.RUN_MANUAL_DAILY_PIPELINE_JOB, jobRepository)
            .listener(executionListener)
            .start(runManualDailyMarketDataPipelineStep)
            .build();
    }
}
