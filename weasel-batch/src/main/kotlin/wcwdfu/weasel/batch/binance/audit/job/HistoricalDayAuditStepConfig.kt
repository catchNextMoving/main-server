package wcwdfu.weasel.batch.binance.audit.job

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
import wcwdfu.weasel.batch.binance.audit.HistoricalDayAuditRequest
import wcwdfu.weasel.batch.binance.audit.execution.HistoricalDayAuditService
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

@Configuration
class HistoricalDayAuditStepConfig {
    @Bean
    fun auditHistoricalBinanceDayStep(
        jobRepository: JobRepository,
        transactionManager: PlatformTransactionManager,
        environment: Environment,
        auditService: HistoricalDayAuditService
    ): Step? {
        return StepBuilder("auditHistoricalBinanceDayStep", jobRepository)
            .tasklet(Tasklet { contribution: StepContribution?, chunkContext: ChunkContext ->
                val result = auditService.audit(HistoricalDayAuditRequest.Companion.from(environment))
                val context = contribution!!.getStepExecution().getExecutionContext()
                context.putInt(
                    BinanceBatchObservationContract.ARCHIVE_CATALOG_SYMBOL_COUNT,
                    result.archiveCatalogSymbolCount()
                )
                context.putInt(
                    BinanceBatchObservationContract.ARCHIVE_AVAILABLE_SYMBOL_COUNT,
                    result.archiveAvailableSymbolCount()
                )
                context.putInt(
                    BinanceBatchObservationContract.DATABASE_PRESENT_SYMBOL_COUNT,
                    result.databasePresentSymbolCount()
                )
                context.putInt(BinanceBatchObservationContract.MISSING_SYMBOL_COUNT, result.missingSymbolCount())
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }
}
