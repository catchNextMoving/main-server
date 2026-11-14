package wcwdfu.weasel.batch.binance.recovery.job

import org.springframework.batch.core.job.Job
import org.springframework.batch.core.job.builder.JobBuilder
import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.step.Step
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

@Configuration
class HistoricalMonthRecoveryJobConfig {
    @Bean
    fun runHistoricalMonthRecoveryJob(
        jobRepository: JobRepository,
        @Qualifier("runHistoricalMonthRecoveryStep") runHistoricalMonthRecoveryStep: Step,
        executionListener: ManualMonthlyRecoveryExecutionListener?
    ): Job? {
        return JobBuilder(BinanceBatchObservationContract.RUN_HISTORICAL_MONTH_RECOVERY_JOB, jobRepository)
            .listener(executionListener)
            .start(runHistoricalMonthRecoveryStep)
            .build()
    }
}
