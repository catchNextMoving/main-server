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
import wcwdfu.weasel.batch.binance.importing.discovery.BinanceMonthlyDiscoveryRequest
import wcwdfu.weasel.batch.binance.importing.discovery.BinanceMonthlyDiscoveryService
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

@Configuration
class BinanceKlineDiscoveryStepConfig {
    @Bean
    fun discoverMonthlyKlineStep(
        jobRepository: JobRepository,
        transactionManager: PlatformTransactionManager,
        environment: Environment,
        monthlyDiscoveryService: BinanceMonthlyDiscoveryService
    ): Step? {
        return StepBuilder("discoverMonthlyKlineStep", jobRepository)
            .tasklet(Tasklet { contribution: StepContribution?, chunkContext: ChunkContext ->
                val result = monthlyDiscoveryService.discover(
                    BinanceMonthlyDiscoveryRequest.Companion.from(environment)
                )
                val context = contribution!!.getStepExecution().getExecutionContext()
                context.putInt(BinanceBatchObservationContract.SCANNED_FILE_COUNT, result.scannedFileCount)
                context.putInt(BinanceBatchObservationContract.CREATED_FILE_COUNT, result.createdFileCount)
                context.putInt(BinanceBatchObservationContract.EXISTING_FILE_COUNT, result.existingFileCount)
                RepeatStatus.FINISHED
            }, transactionManager)
            .build()
    }
}
