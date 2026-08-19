package wcwdfu.weasel.batch.binance.job;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.dto.DailyMarketDataCoordinatorResult;
import wcwdfu.weasel.batch.binance.pipeline.DailyMarketDataCoordinatorService;

@Configuration
public class ManualDailyBinancePipelineStepConfig {

    @Bean
    Step runManualDailyMarketDataPipelineStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        ManualDailyBatchRequestService requestService,
        DailyMarketDataCoordinatorService coordinatorService,
        DailyBatchExecutionAuditService auditService,
        Clock clock
    ) {
        return new StepBuilder("runManualDailyMarketDataPipelineStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                Long requestId = Long.valueOf(contribution.getStepExecution().getJobParameters()
                    .getString("manualRequestId"));
                var request = requestService.coordinatorRequest(requestId);
                var targetDay = request.pipelineRequest().sourceCheckRequest().targetDay();
                Long executionId = contribution.getStepExecution().getJobExecution().getId();
                auditService.recordTargets(executionId, List.of(targetDay), targetDay, Instant.now(clock));
                DailyMarketDataCoordinatorResult result = coordinatorService.coordinate(
                    request,
                    List.of(targetDay),
                    executionId
                );
                var context = contribution.getStepExecution().getExecutionContext();
                context.putInt("plannedRunCount", result.plannedRunCount());
                context.putInt("completedRunCount", result.completedRunCount());
                context.putInt("waitingRunCount", result.waitingRunCount());
                context.putInt("staleRunCount", result.staleRunCount());
                context.putInt("failedRunCount", result.failedRunCount());
                context.putInt("retryExhaustedRunCount", result.retryExhaustedRunCount());
                if (result.completedRunCount() != 1) {
                    throw new IllegalStateException(
                        "Manual daily pipeline did not complete its exact target day. targetDay=" + targetDay
                    );
                }
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
