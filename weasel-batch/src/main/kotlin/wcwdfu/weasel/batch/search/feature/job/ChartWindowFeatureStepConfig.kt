package wcwdfu.weasel.batch.search.feature.job

import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.scope.context.ChunkContext
import org.springframework.batch.core.step.Step
import org.springframework.batch.core.step.StepContribution
import org.springframework.batch.core.step.builder.StepBuilder
import org.springframework.batch.core.step.tasklet.Tasklet
import org.springframework.batch.infrastructure.repeat.RepeatStatus
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.transaction.PlatformTransactionManager
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationRequest
import wcwdfu.weasel.batch.search.feature.generation.ChartWindowFeatureGenerationService
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

@Configuration
class ChartWindowFeatureStepConfig {
    @Bean
    fun generateChartWindowFeaturesStep(
        jobRepository: JobRepository,
        transactionManager: PlatformTransactionManager,
        environment: Environment,
        featureGenerationService: ChartWindowFeatureGenerationService
    ): Step? {
        return StepBuilder("generateChartWindowFeaturesStep", jobRepository)
            .tasklet(Tasklet { contribution: StepContribution?, chunkContext: ChunkContext ->
                val result = featureGenerationService.generate(
                    ChartWindowFeatureGenerationRequest.from(environment)
                )
                val context = contribution!!.getStepExecution().getExecutionContext()
                context.putInt(BinanceBatchObservationContract.SELECTED_SYMBOL_COUNT, result!!.selectedSymbolCount)
                context.putLong(BinanceBatchObservationContract.GENERATED_WINDOW_COUNT, result.generatedWindowCount)
                context.putLong(BinanceBatchObservationContract.AFFECTED_ROW_COUNT, result.affectedRowCount)
                context.putLong(BinanceBatchObservationContract.SKIPPED_WINDOW_COUNT, result.skippedWindowCount)
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }
}
