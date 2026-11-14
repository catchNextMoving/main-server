package wcwdfu.weasel.batch.binance.partition.job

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
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionEnsureRequest
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

@Configuration
class CandlePartitionStepConfig {
    @Bean
    fun ensureCandlePartitionsStep(
        jobRepository: JobRepository,
        transactionManager: PlatformTransactionManager,
        environment: Environment,
        partitionManager: KlineCandlePartitionManager
    ): Step? {
        return StepBuilder("ensureCandlePartitionsStep", jobRepository)
            .tasklet(Tasklet { contribution: StepContribution?, chunkContext: ChunkContext ->
                val request: KlineCandlePartitionEnsureRequest =
                    KlineCandlePartitionEnsureRequest.Companion.from(environment)
                val ensuredMonthCount = partitionManager.ensureMonthlyPartitions(
                    request.startMonth!!,
                    request.endMonth
                )
                contribution!!.getStepExecution().getExecutionContext()
                    .putInt(BinanceBatchObservationContract.ENSURED_MONTH_COUNT, ensuredMonthCount)
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }
}
