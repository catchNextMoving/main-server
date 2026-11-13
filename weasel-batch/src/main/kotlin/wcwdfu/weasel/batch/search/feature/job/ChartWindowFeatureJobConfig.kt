package wcwdfu.weasel.batch.search.feature.job

import org.springframework.batch.core.job.Job
import org.springframework.batch.core.job.builder.JobBuilder
import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.step.Step
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

@Configuration
class ChartWindowFeatureJobConfig {
    @Bean
    fun generateChartWindowFeaturesJob(
        jobRepository: JobRepository,
        @Qualifier("generateChartWindowFeaturesStep") generateChartWindowFeaturesStep: Step
    ): Job? {
        return JobBuilder(BinanceBatchObservationContract.GENERATE_CHART_WINDOW_FEATURES_JOB, jobRepository)
            .start(generateChartWindowFeaturesStep)
            .build()
    }
}
