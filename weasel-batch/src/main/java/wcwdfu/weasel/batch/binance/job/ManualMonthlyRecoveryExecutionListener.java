package wcwdfu.weasel.batch.binance.job;

import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.listener.JobExecutionListener;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

@Component
@RequiredArgsConstructor
public class ManualMonthlyRecoveryExecutionListener implements JobExecutionListener {

    private final ManualDailyBatchRequestService requestService;

    @Override
    public void beforeJob(JobExecution execution) {
        if (!supports(execution)) return;
        requestService.markRunning(requestId(execution));
    }

    @Override
    public void afterJob(JobExecution execution) {
        if (!supports(execution)) return;
        requestService.complete(
            requestId(execution), execution.getStatus(), ManualBatchExecutionOutcome.completedWithWarnings(execution),
            ManualBatchExecutionOutcome.errorMessage(execution)
        );
    }

    private boolean supports(JobExecution execution) {
        return BinanceBatchObservationContract.RUN_HISTORICAL_MONTH_RECOVERY_JOB.equals(
            execution.getJobInstance().getJobName()
        ) && execution.getJobParameters().getString(BinanceBatchObservationContract.MANUAL_REQUEST_ID) != null;
    }

    private Long requestId(JobExecution execution) {
        return Long.valueOf(execution.getJobParameters().getString(BinanceBatchObservationContract.MANUAL_REQUEST_ID));
    }
}
