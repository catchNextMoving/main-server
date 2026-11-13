package wcwdfu.weasel.batch.binance.aggregation.job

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
import wcwdfu.weasel.batch.binance.aggregation.KlineCandleAggregationRequest
import wcwdfu.weasel.batch.binance.aggregation.execution.KlineCandleAggregationService
import wcwdfu.weasel.batch.binance.partition.KlineCandlePartitionManager
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

@Configuration
class CandleAggregationStepConfig {
    @Bean
    fun aggregateKlineCandlesStep(
        jobRepository: JobRepository,
        transactionManager: PlatformTransactionManager,
        environment: Environment,
        aggregationService: KlineCandleAggregationService,
        partitionManager: KlineCandlePartitionManager
    ): Step? {
        return StepBuilder("aggregateKlineCandlesStep", jobRepository)
            .tasklet(Tasklet { contribution: StepContribution?, chunkContext: ChunkContext ->
                val request = KlineCandleAggregationRequest.from(environment)
                if ("1d" == request.sourceInterval) {
                    partitionManager.ensureDailyDerivedPartitions(
                        request.rangeStartInclusive(),
                        request.rangeEndExclusive()!!
                    )
                }
                val result = aggregationService.aggregate(request)
                contribution!!.getStepExecution().getExecutionContext()
                    .putInt(BinanceBatchObservationContract.AFFECTED_ROW_COUNT, result.affectedRowCount)
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }
}
