package wcwdfu.weasel.batch.binance.job;

import java.time.Clock;
import java.time.Instant;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.listener.JobExecutionListener;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchTriggerType;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

@Component
@RequiredArgsConstructor
public class ManualDailyBatchExecutionListener implements JobExecutionListener {

    private final DailyBatchExecutionAuditService auditService;
    private final ManualDailyBatchRequestService requestService;
    private final Clock clock;

    @Override
    public void beforeJob(JobExecution jobExecution) {
        if (!supports(jobExecution)) return;
        Long requestId = requestId(jobExecution);
        var manualRequest = requestService.require(requestId);
        var coordinatorRequest = requestService.coordinatorRequest(requestId);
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
        String errorMessage = jobExecution.getFailureExceptions().stream()
            .map(Throwable::getMessage)
            .filter(message -> message != null && !message.isBlank())
            .collect(Collectors.joining(" | "));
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
                completedWithWarnings(jobExecution),
                errorMessage
            );
        }
    }

    private boolean completedWithWarnings(JobExecution jobExecution) {
        if (jobExecution.getStatus() != org.springframework.batch.core.BatchStatus.COMPLETED) return false;
        return jobExecution.getStepExecutions().stream()
            .map(step -> step.getExecutionContext())
            .anyMatch(context -> BinanceBatchObservationContract.warningMetrics().stream()
                .map(context::get)
                .anyMatch(this::positive));
    }

    private boolean positive(Object value) {
        return value instanceof Number number && number.longValue() > 0;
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
