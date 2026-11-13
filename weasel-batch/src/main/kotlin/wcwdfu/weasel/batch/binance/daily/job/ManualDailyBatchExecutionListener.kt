package wcwdfu.weasel.batch.binance.daily.job

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.batch.core.job.JobExecution
import org.springframework.batch.core.listener.JobExecutionListener
import org.springframework.stereotype.Component
import wcwdfu.weasel.batch.binance.daily.coordination.DailyBatchExecutionAuditService
import wcwdfu.weasel.batch.binance.manual.ManualBatchExecutionOutcome
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchTriggerType
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract
import java.time.Clock
import java.time.Instant

@Component
class ManualDailyBatchExecutionListener(
    private val auditService: DailyBatchExecutionAuditService,
    private val requestService: ManualBatchRequestService,
    private val requestFactory: ManualDailyBatchRequestFactory,
    private val clock: Clock
) : JobExecutionListener  {

    override fun beforeJob(jobExecution: JobExecution) {
        if (!supports(jobExecution)) return
        val requestId = requestId(jobExecution)
        val manualRequest = requestService.require(requestId!!)
        val coordinatorRequest = requestFactory.coordinatorRequest(requestId)
        auditService.start(
            jobExecution.getId(),
            coordinatorRequest.pipelineRequest!!.sourceCheckRequest!!.scopeKey(),
            DailyMarketDataBatchTriggerType.MANUAL,
            manualRequest,
            Instant.now(clock)
        )
        requestService.markRunning(requestId)
    }

    override fun afterJob(jobExecution: JobExecution) {
        if (!supports(jobExecution)) return
        val errorMessage = ManualBatchExecutionOutcome.errorMessage(jobExecution)
        val requestId = requestId(jobExecution)
        try {
            auditService.complete(
                jobExecution.getId(),
                DailyMarketDataBatchExecutionStatus.valueOf(jobExecution.getStatus().name),
                Instant.now(clock)
            )
        } finally {
            requestService.complete(
                requestId!!,
                jobExecution.getStatus(),
                ManualBatchExecutionOutcome.completedWithWarnings(jobExecution),
                errorMessage
            )
        }
    }

    private fun requestId(jobExecution: JobExecution): Long? {
        val value = jobExecution.getJobParameters().getString(BinanceBatchObservationContract.MANUAL_REQUEST_ID)
        require(!(value == null || value.isJavaBlank())) { "manual-request-id is required." }
        return value.toLong()
    }

    private fun supports(jobExecution: JobExecution): Boolean {
        return jobExecution.getJobParameters().getString(BinanceBatchObservationContract.MANUAL_REQUEST_ID) != null
                && BinanceBatchObservationContract.RUN_MANUAL_DAILY_PIPELINE_JOB == jobExecution.getJobInstance()
            .getJobName()
    }
}
