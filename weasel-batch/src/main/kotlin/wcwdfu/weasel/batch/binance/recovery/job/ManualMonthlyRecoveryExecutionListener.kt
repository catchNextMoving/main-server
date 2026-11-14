package wcwdfu.weasel.batch.binance.recovery.job

import org.springframework.batch.core.job.JobExecution
import org.springframework.batch.core.listener.JobExecutionListener
import org.springframework.stereotype.Component
import wcwdfu.weasel.batch.binance.manual.ManualBatchExecutionOutcome
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract

@Component
class ManualMonthlyRecoveryExecutionListener(
    private val requestService: ManualBatchRequestService
) : JobExecutionListener  {

    override fun beforeJob(execution: JobExecution) {
        if (!supports(execution)) return
        requestService.markRunning(requestId(execution)!!)
    }

    override fun afterJob(execution: JobExecution) {
        if (!supports(execution)) return
        requestService.complete(
            requestId(execution)!!, execution.getStatus(), ManualBatchExecutionOutcome.completedWithWarnings(execution),
            ManualBatchExecutionOutcome.errorMessage(execution)
        )
    }

    private fun supports(execution: JobExecution): Boolean {
        return BinanceBatchObservationContract.RUN_HISTORICAL_MONTH_RECOVERY_JOB == execution.getJobInstance()
            .getJobName() && execution.getJobParameters().getString(
            BinanceBatchObservationContract.MANUAL_REQUEST_ID
        ) != null
    }

    private fun requestId(execution: JobExecution): Long? {
        return execution.getJobParameters().getString(BinanceBatchObservationContract.MANUAL_REQUEST_ID)!!.toLong()
    }
}
