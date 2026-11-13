package wcwdfu.weasel.batch.binance.importing.job

import org.springframework.batch.core.job.Job
import org.springframework.batch.core.job.builder.JobBuilder
import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.step.Step
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

@Configuration
class BinanceImportJobConfig {
    @Bean
    fun discoverMonthlyKlineJob(
        jobRepository: JobRepository,
        @Qualifier("discoverMonthlyKlineStep") discoverMonthlyKlineStep: Step
    ): Job? {
        return JobBuilder(BinanceBatchObservationContract.DISCOVER_MONTHLY_JOB, jobRepository)
            .start(discoverMonthlyKlineStep)
            .build()
    }

    @Bean
    fun ingestPendingKlineJob(
        jobRepository: JobRepository,
        @Qualifier("ingestPendingKlineStep") ingestPendingKlineStep: Step
    ): Job? {
        return JobBuilder(BinanceBatchObservationContract.INGEST_PENDING_JOB, jobRepository)
            .start(ingestPendingKlineStep)
            .build()
    }

    @Bean
    fun ingestSingleKlineFileJob(
        jobRepository: JobRepository,
        @Qualifier("ingestSingleKlineFileStep") ingestSingleKlineFileStep: Step
    ): Job? {
        return JobBuilder(BinanceBatchObservationContract.INGEST_SINGLE_JOB, jobRepository)
            .start(ingestSingleKlineFileStep)
            .build()
    }

    @Bean
    fun discoverAndIngestKlineJob(
        jobRepository: JobRepository,
        @Qualifier("discoverMonthlyKlineStep") discoverMonthlyKlineStep: Step,
        @Qualifier("ingestPendingKlineStep") ingestPendingKlineStep: Step?
    ): Job? {
        return JobBuilder(BinanceBatchObservationContract.DISCOVER_AND_INGEST_JOB, jobRepository)
            .start(discoverMonthlyKlineStep)
            .next(ingestPendingKlineStep)
            .build()
    }
}
