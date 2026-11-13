package wcwdfu.weasel.batch.binance.recovery.job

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
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest
import wcwdfu.weasel.batch.binance.recovery.execution.HistoricalMonthRecoveryPipelineService
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

@Configuration
class HistoricalMonthRecoveryStepConfig {
    @Bean
    fun runHistoricalMonthRecoveryStep(
        jobRepository: JobRepository,
        transactionManager: PlatformTransactionManager,
        environment: Environment,
        pipelineService: HistoricalMonthRecoveryPipelineService,
        requestFactory: ManualMonthlyRecoveryRequestFactory
    ): Step? {
        return StepBuilder("runHistoricalMonthRecoveryStep", jobRepository)
            .tasklet(Tasklet { contribution: StepContribution?, chunkContext: ChunkContext ->
                val requestId = contribution!!.getStepExecution().getJobExecution()
                    .getJobParameters().getString(BinanceBatchObservationContract.MANUAL_REQUEST_ID)
                val result = pipelineService.run(
                    if (requestId == null)
                        HistoricalMonthRecoveryRequest.from(environment)
                    else
                        requestFactory.monthlyRequest(requestId.toLong())
                )
                val context = contribution.getStepExecution().getExecutionContext()
                context.putInt(BinanceBatchObservationContract.CATALOG_SYMBOL_COUNT, result.catalogSymbolCount)
                context.putInt(BinanceBatchObservationContract.MONTH_SOURCE_SYMBOL_COUNT, result.monthSourceSymbolCount)
                context.putInt(BinanceBatchObservationContract.TASK_COUNT, result.taskCount)
                context.putInt(BinanceBatchObservationContract.COMPLETED_TASK_COUNT, result.completedTaskCount)
                context.putInt(BinanceBatchObservationContract.FAILED_TASK_COUNT, result.failedTaskCount)
                context.putInt(
                    BinanceBatchObservationContract.SOURCE_INCOMPLETE_TASK_COUNT,
                    result.sourceIncompleteTaskCount
                )
                context.putInt(BinanceBatchObservationContract.IMPORTED_FILE_COUNT, result.importedFileCount)
                context.putLong(BinanceBatchObservationContract.SOURCE_CANDLE_ROW_COUNT, result.sourceCandleRowCount)
                context.putInt(BinanceBatchObservationContract.AGGREGATED_ROW_COUNT, result.aggregatedRowCount)
                context.putLong(BinanceBatchObservationContract.GENERATED_FEATURE_COUNT, result.generatedFeatureCount)
                context.putLong(BinanceBatchObservationContract.AFFECTED_FEATURE_COUNT, result.affectedFeatureCount)
                context.putLong(BinanceBatchObservationContract.SKIPPED_FEATURE_COUNT, result.skippedFeatureCount)
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }
}
