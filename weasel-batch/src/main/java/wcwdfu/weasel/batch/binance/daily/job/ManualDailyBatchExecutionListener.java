package wcwdfu.weasel.batch.binance.daily.job;

import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.listener.JobExecutionListener;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.daily.coordination.DailyBatchExecutionAuditService;
import wcwdfu.weasel.batch.binance.manual.ManualBatchExecutionOutcome;
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchTriggerType;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

@Component
@RequiredArgsConstructor
public class ManualDailyBatchExecutionListener implements JobExecutionListener {

    private final DailyBatchExecutionAuditService auditService;
    private final ManualBatchRequestService requestService;
    private final ManualDailyBatchRequestFactory requestFactory;
    private final Clock clock;

    @Override
    public void beforeJob(JobExecution jobExecution) {
        if (!supports(jobExecution)) return;
        Long requestId = requestId(jobExecution);
        var manualRequest = requestService.require(requestId);
        var coordinatorRequest = requestFactory.coordinatorRequest(requestId);
        auditService.start(
            jobExecution.getId(),
            coordinatorRequest.pipelineRequest().sourceCheckRequest().scopeKey(),
            DailyMarketDataBatchTriggerType.MANUAL,
            manualRequest,
            Instant.now(clock)
        );
        requestService.markRunning(requestId);
    }

    @Override
    public void afterJob(JobExecution jobExecution) {
        if (!supports(jobExecution)) return;
        String errorMessage = ManualBatchExecutionOutcome.errorMessage(jobExecution);
        Long requestId = requestId(jobExecution);
        try {
            auditService.complete(
                jobExecution.getId(),
                DailyMarketDataBatchExecutionStatus.valueOf(jobExecution.getStatus().name()),
                Instant.now(clock)
            );
        } finally {
            requestService.complete(
                requestId,
                jobExecution.getStatus(),
                ManualBatchExecutionOutcome.completedWithWarnings(jobExecution),
                errorMessage
            );
        }
    }

    private Long requestId(JobExecution jobExecution) {
        String value = jobExecution.getJobParameters().getString(BinanceBatchObservationContract.MANUAL_REQUEST_ID);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("manual-request-id is required.");
        }
        return Long.valueOf(value);
    }

    private boolean supports(JobExecution jobExecution) {
        return jobExecution.getJobParameters().getString(BinanceBatchObservationContract.MANUAL_REQUEST_ID) != null
            && BinanceBatchObservationContract.RUN_MANUAL_DAILY_PIPELINE_JOB.equals(
                jobExecution.getJobInstance().getJobName()
            );
    }
}
