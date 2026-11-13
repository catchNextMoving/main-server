package wcwdfu.weasel.batch.binance.daily.job

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.Arrays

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
import wcwdfu.weasel.batch.binance.catalog.observation.BinanceSymbolCatalogSyncRequest
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest
import wcwdfu.weasel.batch.binance.daily.coordination.DailyBatchExecutionAuditService
import wcwdfu.weasel.batch.binance.daily.coordination.DailyMarketDataCoordinatorService
import wcwdfu.weasel.batch.binance.daily.preparation.DailySymbolCatalogSynchronizationService
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.util.*

@Configuration
class DailyBinancePipelineStepConfig {
    @Bean
    fun prepareDailyMarketDataPipelineStep(
        jobRepository: JobRepository,
        transactionManager: PlatformTransactionManager,
        environment: Environment,
        clock: Clock,
        coordinatorService: DailyMarketDataCoordinatorService,
        dailyCatalogSyncService: DailySymbolCatalogSynchronizationService,
        executionAuditService: DailyBatchExecutionAuditService
    ): Step? {
        return StepBuilder("prepareDailyMarketDataPipelineStep", jobRepository)
            .tasklet(Tasklet { contribution: StepContribution?, chunkContext: ChunkContext ->
                val request = DailyMarketDataCoordinatorRequest.from(environment, clock)
                val targetDays = executionAuditService.recordTargets(
                    contribution!!.getStepExecution().getJobExecution().getId(),
                    coordinatorService.plan(request)!!,
                    request.pipelineRequest!!.sourceCheckRequest!!.targetDay,
                    Instant.now(clock)
                )
                contribution.getStepExecution().getJobExecution().getExecutionContext()
                    .putString(
                        "dailyCoordinatorTargetDays", targetDays!!.stream()
                            .map<String> { obj: LocalDate -> obj.toString() }
                            .reduce { left: String?, right: String -> left + "," + right }
                            .orElse(""))
                if (targetDays.isEmpty()) {
                    contribution.getStepExecution().getExecutionContext()
                        .put("dailyPipelineAlreadyCompleted", true)
                    return@Tasklet RepeatStatus.FINISHED
                }
                val sourceRequest = request.pipelineRequest.sourceCheckRequest
                val result = dailyCatalogSyncService.synchronize(
                    BinanceSymbolCatalogSyncRequest.from(environment),
                    sourceRequest
                )
                val context = contribution.getStepExecution().getExecutionContext()
                context.putInt(BinanceBatchObservationContract.OBSERVED_SYMBOL_COUNT, result!!.observedSymbolCount)
                context.putInt(BinanceBatchObservationContract.CREATED_SYMBOL_COUNT, result.createdSymbolCount)
                context.putInt(BinanceBatchObservationContract.UPDATED_SYMBOL_COUNT, result.updatedSymbolCount)
                context.putInt(
                    BinanceBatchObservationContract.STATUS_CHANGED_SYMBOL_COUNT,
                    result.statusChangedSymbolCount
                )
                context.putInt(BinanceBatchObservationContract.MISSING_SYMBOL_COUNT, result.missingSymbolCount)
                context.putInt(BinanceBatchObservationContract.DELISTED_BY_ABSENCE_COUNT, result.delistedByAbsenceCount)
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }

    @Bean
    fun coordinateDailyMarketDataPipelinesStep(
        jobRepository: JobRepository,
        transactionManager: PlatformTransactionManager,
        environment: Environment,
        clock: Clock?,
        coordinatorService: DailyMarketDataCoordinatorService
    ): Step? {
        return StepBuilder("coordinateDailyMarketDataPipelinesStep", jobRepository)
            .tasklet(Tasklet { contribution: StepContribution?, chunkContext: ChunkContext ->
                val value = contribution!!.getStepExecution().getJobExecution().getExecutionContext()
                    .getString("dailyCoordinatorTargetDays", "")
                val targetDays = if (value.isJavaBlank()) mutableListOf<LocalDate>() else
                    Arrays.stream<String?>(value.split(",".toRegex()).dropLastWhile { it.isEmpty() }.toTypedArray())
                        .map<LocalDate> { text: String -> LocalDate.parse(text) }.toList()
                val result = coordinatorService.coordinate(
                    DailyMarketDataCoordinatorRequest.from(environment, clock),
                    targetDays,
                    contribution.getStepExecution().getJobExecution().getId()
                )
                val context = contribution.getStepExecution().getExecutionContext()
                result.metrics()!!.forEach { (key: String?, value: Number?) -> context.put(key!!, value) }
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }
}
