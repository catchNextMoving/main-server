package wcwdfu.weasel.batch.binance.aggregation.job

import org.springframework.batch.core.job.Job
import org.springframework.batch.core.job.builder.JobBuilder
import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.step.Step
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

@Configuration
class CandleAggregationJobConfig {
    @Bean
    fun aggregateKlineCandlesJob(
        jobRepository: JobRepository,
        @Qualifier("aggregateKlineCandlesStep") aggregateKlineCandlesStep: Step
    ): Job? {
        return JobBuilder(BinanceBatchObservationContract.AGGREGATE_CANDLES_JOB, jobRepository)
            .start(aggregateKlineCandlesStep)
            .build()
    }
}
