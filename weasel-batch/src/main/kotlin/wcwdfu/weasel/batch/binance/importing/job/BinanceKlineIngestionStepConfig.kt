package wcwdfu.weasel.batch.binance.importing.job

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
import wcwdfu.weasel.batch.binance.importing.pending.BinancePendingIngestionRequest
import wcwdfu.weasel.batch.binance.importing.pending.BinancePendingIngestionService
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionRequest
import wcwdfu.weasel.batch.binance.ingestion.BinanceKlineIngestionService
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

@Configuration
class BinanceKlineIngestionStepConfig {
    @Bean
    fun ingestPendingKlineStep(
        jobRepository: JobRepository,
        transactionManager: PlatformTransactionManager,
        environment: Environment,
        pendingIngestionService: BinancePendingIngestionService
    ): Step? {
        return StepBuilder("ingestPendingKlineStep", jobRepository)
            .tasklet(Tasklet { contribution: StepContribution?, chunkContext: ChunkContext ->
                val result = pendingIngestionService.ingest(
                    BinancePendingIngestionRequest.from(environment)
                )
                val context = contribution!!.getStepExecution().getExecutionContext()
                context.putInt(BinanceBatchObservationContract.SELECTED_FILE_COUNT, result.selectedFileCount)
                context.putInt(BinanceBatchObservationContract.IMPORTED_FILE_COUNT, result.importedFileCount)
                context.putInt(BinanceBatchObservationContract.FAILED_FILE_COUNT, result.failedFileCount)
                context.putInt(BinanceBatchObservationContract.PARSED_ROW_COUNT, result.parsedRowCount)
                context.putInt(BinanceBatchObservationContract.AFFECTED_ROW_COUNT, result.affectedRowCount)
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }

    @Bean
    fun ingestSingleKlineFileStep(
        jobRepository: JobRepository,
        transactionManager: PlatformTransactionManager,
        environment: Environment,
        ingestionService: BinanceKlineIngestionService
    ): Step? {
        return StepBuilder("ingestSingleKlineFileStep", jobRepository)
            .tasklet(Tasklet { contribution: StepContribution?, chunkContext: ChunkContext ->
                val result = ingestionService.ingest(
                    BinanceKlineIngestionRequest.from(environment)
                )
                val context = contribution!!.getStepExecution().getExecutionContext()
                context.putString("sourceUrl", result.sourceUrl)
                context.putInt(BinanceBatchObservationContract.PARSED_ROW_COUNT, result.parsedRowCount)
                context.putInt(BinanceBatchObservationContract.AFFECTED_ROW_COUNT, result.affectedRowCount)
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }
}
