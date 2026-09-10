package wcwdfu.weasel.batch.binance.daily.job;

import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.listener.JobExecutionListener;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest;
import wcwdfu.weasel.batch.binance.daily.coordination.DailyBatchExecutionAuditService;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

@Component
@RequiredArgsConstructor
public class DailyBatchExecutionListener implements JobExecutionListener {

    private final DailyBatchExecutionAuditService auditService;
    private final Environment environment;
    private final Clock clock;

    @Override
    public void beforeJob(JobExecution jobExecution) {
        if (!supports(jobExecution)) return;
        auditService.start(
            jobExecution.getId(),
            DailyMarketDataCoordinatorRequest.from(environment, clock).pipelineRequest().sourceCheckRequest().scopeKey(),
            Instant.now(clock)
        );
    }

    @Override
    public void afterJob(JobExecution jobExecution) {
        if (!supports(jobExecution)) return;
        auditService.complete(
            jobExecution.getId(),
            DailyMarketDataBatchExecutionStatus.valueOf(jobExecution.getStatus().name()),
            Instant.now(clock)
        );
    }

    private boolean supports(JobExecution jobExecution) {
        return jobExecution.getJobParameters().getString(BinanceBatchObservationContract.MANUAL_REQUEST_ID) == null
            && BinanceBatchObservationContract.RUN_DAILY_PIPELINE_JOB.equals(
                jobExecution.getJobInstance().getJobName()
            );
    }
}
