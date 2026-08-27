package wcwdfu.weasel.batch.binance.job;

import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.COMPLETED_RUN_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.CREATED_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.DELISTED_BY_ABSENCE_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.FAILED_RUN_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.MISSING_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.OBSERVED_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.PLANNED_RUN_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.RETRY_EXHAUSTED_RUN_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.STALE_RUN_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.STATUS_CHANGED_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.UPDATED_SYMBOL_COUNT;
import static wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract.WAITING_RUN_COUNT;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import wcwdfu.weasel.batch.binance.discovery.DailySymbolCatalogSynchronizationService;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncRequest;
import wcwdfu.weasel.batch.binance.dto.BinanceSymbolCatalogSyncResult;
import wcwdfu.weasel.batch.binance.dto.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.batch.binance.dto.DailyMarketDataCoordinatorRequest;
import wcwdfu.weasel.batch.binance.dto.DailyMarketDataCoordinatorResult;
import wcwdfu.weasel.batch.binance.pipeline.DailyMarketDataCoordinatorService;

@Configuration
public class DailyBinancePipelineStepConfig {

    @Bean
    Step prepareDailyMarketDataPipelineStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        Clock clock,
        DailyMarketDataCoordinatorService coordinatorService,
        DailySymbolCatalogSynchronizationService dailyCatalogSyncService,
        DailyBatchExecutionAuditService executionAuditService
    ) {
        return new StepBuilder("prepareDailyMarketDataPipelineStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                DailyMarketDataCoordinatorRequest request = DailyMarketDataCoordinatorRequest.from(environment, clock);
                List<LocalDate> targetDays = executionAuditService.recordTargets(
                    contribution.getStepExecution().getJobExecution().getId(),
                    coordinatorService.plan(request),
                    request.pipelineRequest().sourceCheckRequest().targetDay(),
                    Instant.now(clock)
                );
                contribution.getStepExecution().getJobExecution().getExecutionContext()
                    .putString("dailyCoordinatorTargetDays", targetDays.stream()
                        .map(LocalDate::toString)
                        .reduce((left, right) -> left + "," + right)
                        .orElse(""));
                if (targetDays.isEmpty()) {
                    contribution.getStepExecution().getExecutionContext()
                        .put("dailyPipelineAlreadyCompleted", true);
                    return RepeatStatus.FINISHED;
                }
                DailyKlineSourceCheckRequest sourceRequest = request.pipelineRequest().sourceCheckRequest();
                BinanceSymbolCatalogSyncResult result = dailyCatalogSyncService.synchronize(
                    BinanceSymbolCatalogSyncRequest.from(environment),
                    sourceRequest
                );
                var context = contribution.getStepExecution().getExecutionContext();
                context.putInt(OBSERVED_SYMBOL_COUNT, result.observedSymbolCount());
                context.putInt(CREATED_SYMBOL_COUNT, result.createdSymbolCount());
                context.putInt(UPDATED_SYMBOL_COUNT, result.updatedSymbolCount());
                context.putInt(STATUS_CHANGED_SYMBOL_COUNT, result.statusChangedSymbolCount());
                context.putInt(MISSING_SYMBOL_COUNT, result.missingSymbolCount());
                context.putInt(DELISTED_BY_ABSENCE_COUNT, result.delistedByAbsenceCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }

    @Bean
    Step coordinateDailyMarketDataPipelinesStep(
        JobRepository jobRepository,
        PlatformTransactionManager transactionManager,
        Environment environment,
        Clock clock,
        DailyMarketDataCoordinatorService coordinatorService
    ) {
        return new StepBuilder("coordinateDailyMarketDataPipelinesStep", jobRepository)
            .tasklet((contribution, chunkContext) -> {
                String value = contribution.getStepExecution().getJobExecution().getExecutionContext()
                    .getString("dailyCoordinatorTargetDays", "");
                List<LocalDate> targetDays = value.isBlank()
                    ? List.of()
                    : Arrays.stream(value.split(",")).map(LocalDate::parse).toList();
                DailyMarketDataCoordinatorResult result = coordinatorService.coordinate(
                    DailyMarketDataCoordinatorRequest.from(environment, clock),
                    targetDays,
                    contribution.getStepExecution().getJobExecution().getId()
                );
                var context = contribution.getStepExecution().getExecutionContext();
                context.putInt(PLANNED_RUN_COUNT, result.plannedRunCount());
                context.putInt(COMPLETED_RUN_COUNT, result.completedRunCount());
                context.putInt(WAITING_RUN_COUNT, result.waitingRunCount());
                context.putInt(STALE_RUN_COUNT, result.staleRunCount());
                context.putInt(FAILED_RUN_COUNT, result.failedRunCount());
                context.putInt(RETRY_EXHAUSTED_RUN_COUNT, result.retryExhaustedRunCount());
                return RepeatStatus.FINISHED;
            }, transactionManager)
            .build();
    }
}
