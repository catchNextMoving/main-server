package wcwdfu.weasel.batch.binance.daily.job

import org.springframework.batch.core.job.JobExecution
import org.springframework.batch.core.listener.JobExecutionListener
import org.springframework.core.env.Environment
import org.springframework.stereotype.Component
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest
import wcwdfu.weasel.batch.binance.daily.coordination.DailyBatchExecutionAuditService
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract
import java.time.Clock
import java.time.Instant

@Component
class DailyBatchExecutionListener(
    private val auditService: DailyBatchExecutionAuditService,
    private val environment: Environment,
    private val clock: Clock
) : JobExecutionListener  {

    override fun beforeJob(jobExecution: JobExecution) {
        if (!supports(jobExecution)) return
        auditService.start(
            jobExecution.getId(),
            DailyMarketDataCoordinatorRequest.from(environment, clock).pipelineRequest!!.sourceCheckRequest!!.scopeKey(),
            Instant.now(clock)
        )
    }

    override fun afterJob(jobExecution: JobExecution) {
        if (!supports(jobExecution)) return
        auditService.complete(
            jobExecution.getId(),
            DailyMarketDataBatchExecutionStatus.valueOf(jobExecution.getStatus().name),
            Instant.now(clock)
        )
    }

    private fun supports(jobExecution: JobExecution): Boolean {
        return jobExecution.getJobParameters().getString(BinanceBatchObservationContract.MANUAL_REQUEST_ID) == null
                && BinanceBatchObservationContract.RUN_DAILY_PIPELINE_JOB == jobExecution.getJobInstance().getJobName()
    }
}
