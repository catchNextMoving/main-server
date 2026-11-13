package wcwdfu.weasel.batch.binance.daily.job

import org.springframework.batch.core.job.Job
import org.springframework.batch.core.job.builder.JobBuilder
import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.step.Step
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

@Configuration
class DailyMarketDataJobConfig {
    @Bean
    fun runDailyMarketDataPipelineJob(
        jobRepository: JobRepository,
        @Qualifier("prepareDailyMarketDataPipelineStep") prepareDailyMarketDataPipelineStep: Step,
        @Qualifier("coordinateDailyMarketDataPipelinesStep") coordinateDailyMarketDataPipelinesStep: Step?,
        executionListener: DailyBatchExecutionListener?
    ): Job? {
        return JobBuilder(BinanceBatchObservationContract.RUN_DAILY_PIPELINE_JOB, jobRepository)
            .listener(executionListener)
            .start(prepareDailyMarketDataPipelineStep)
            .next(coordinateDailyMarketDataPipelinesStep)
            .build()
    }

    @Bean
    fun runManualDailyMarketDataPipelineJob(
        jobRepository: JobRepository,
        @Qualifier("runManualDailyMarketDataPipelineStep") runManualDailyMarketDataPipelineStep: Step,
        executionListener: ManualDailyBatchExecutionListener?
    ): Job? {
        return JobBuilder(BinanceBatchObservationContract.RUN_MANUAL_DAILY_PIPELINE_JOB, jobRepository)
            .listener(executionListener)
            .start(runManualDailyMarketDataPipelineStep)
            .build()
    }
}
