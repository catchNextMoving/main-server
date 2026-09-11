package wcwdfu.weasel.batch.binance.daily.job;

import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.MANUAL_REQUEST_ID;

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
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorResult;
import wcwdfu.weasel.batch.binance.daily.coordination.DailyBatchExecutionAuditService;
import wcwdfu.weasel.batch.binance.daily.coordination.DailyMarketDataCoordinatorService;

@Configuration
public class ManualDailyBinancePipelineStepConfig {

    @Bean
    Step runManualDailyMarketDataPipelineStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        ManualDailyBatchRequestFactory requestFactory,
        DailyMarketDataCoordinatorService coordinatorService,
        DailyBatchExecutionAuditService auditService,
        Clock clock
    ) {
        return new StepBuilder("runManualDailyMarketDataPipelineStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                Long requestId = Long.valueOf(contribution.getStepExecution().getJobParameters()
                    .getString(MANUAL_REQUEST_ID));
                var request = requestFactory.coordinatorRequest(requestId);
                var targetDay = request.pipelineRequest().sourceCheckRequest().targetDay();
                Long executionId = contribution.getStepExecution().getJobExecution().getId();
                auditService.recordTargets(executionId, List.of(targetDay), targetDay, Instant.now(clock));
                DailyMarketDataCoordinatorResult result = coordinatorService.coordinate(
                    request,
                    List.of(targetDay),
                    executionId
                );
                var context = contribution.getStepExecution().getExecutionContext();
                result.metrics().forEach(context::put);
                if (!hasCompletedWork(result)) {
                    throw new IllegalStateException(
                        "Manual daily pipeline completed no symbols. targetDay=" + targetDay
                    );
                }
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    static boolean hasCompletedWork(DailyMarketDataCoordinatorResult result) {
        return result.completedRunCount() == 1 || result.completedSymbolCount() > 0;
    }
}
