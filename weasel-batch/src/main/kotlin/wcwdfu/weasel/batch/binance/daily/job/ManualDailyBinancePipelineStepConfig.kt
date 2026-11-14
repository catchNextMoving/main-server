package wcwdfu.weasel.batch.binance.daily.job

import org.springframework.batch.core.repository.JobRepository
import org.springframework.batch.core.scope.context.ChunkContext
import org.springframework.batch.core.step.Step
import org.springframework.batch.core.step.StepContribution
import org.springframework.batch.core.step.builder.StepBuilder
import org.springframework.batch.core.step.tasklet.Tasklet
import org.springframework.batch.infrastructure.repeat.RepeatStatus
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.transaction.PlatformTransactionManager
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorResult
import wcwdfu.weasel.batch.binance.daily.coordination.DailyBatchExecutionAuditService
import wcwdfu.weasel.batch.binance.daily.coordination.DailyMarketDataCoordinatorService
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract
import java.time.Clock
import java.time.Instant
import java.time.LocalDate

@Configuration
class ManualDailyBinancePipelineStepConfig {
    @Bean
    fun runManualDailyMarketDataPipelineStep(
        jobRepository: JobRepository,
        transactionManager: PlatformTransactionManager,
        requestFactory: ManualDailyBatchRequestFactory,
        coordinatorService: DailyMarketDataCoordinatorService,
        auditService: DailyBatchExecutionAuditService,
        clock: Clock
    ): Step? {
        return StepBuilder("runManualDailyMarketDataPipelineStep", jobRepository)
            .tasklet(Tasklet { contribution: StepContribution?, chunkContext: ChunkContext ->
                val requestId: Long? = contribution!!.getStepExecution().getJobParameters()
                    .getString(BinanceBatchObservationContract.MANUAL_REQUEST_ID)!!.toLong()
                val request = requestFactory.coordinatorRequest(requestId)
                val targetDay = request.pipelineRequest!!.sourceCheckRequest!!.targetDay
                val executionId = contribution.getStepExecution().getJobExecution().getId()
                auditService.recordTargets(executionId, java.util.List.of<LocalDate>(targetDay), targetDay, Instant.now(clock))
                val result = coordinatorService.coordinate(
                    request,
                    java.util.List.of<LocalDate>(targetDay),
                    executionId
                )
                val context = contribution.getStepExecution().getExecutionContext()
                result.metrics()!!.forEach { (key: String?, value: Number?) -> context.put(key!!, value) }
                check(hasCompletedWork(result)) { "Manual daily pipeline completed no symbols. targetDay=" + targetDay }
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }

    companion object {
        fun hasCompletedWork(result: DailyMarketDataCoordinatorResult): Boolean {
            return result.completedRunCount == 1 || result.completedSymbolCount > 0
        }
    }
}
