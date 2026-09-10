package wcwdfu.weasel.batch.binance.daily.job;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineRequest;
import wcwdfu.weasel.batch.binance.daily.coordination.DailyBatchExecutionAuditService;
import wcwdfu.weasel.batch.binance.daily.preparation.DailyKlineSourceCheckRequest;
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchTriggerType;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

class ManualDailyBatchExecutionListenerTest {

    private final DailyBatchExecutionAuditService auditService = mock(DailyBatchExecutionAuditService.class);
    private final ManualBatchRequestService requestService = mock(ManualBatchRequestService.class);
    private final ManualDailyBatchRequestFactory requestFactory = mock(ManualDailyBatchRequestFactory.class);
    private final Instant now = Instant.parse("2026-08-28T03:00:00Z");
    private final ManualDailyBatchExecutionListener listener = new ManualDailyBatchExecutionListener(
        auditService,
        requestService,
        requestFactory,
        Clock.fixed(now, ZoneOffset.UTC)
    );

    @Test
    void initialAuditFailureStillCompletesManualRequestAsFailed() {
        long requestId = 1L;
        long executionId = 10L;
        JobExecution execution = execution(requestId, executionId);
        DailyMarketDataManualRequest manualRequest = mock(DailyMarketDataManualRequest.class);
        DailyMarketDataCoordinatorRequest coordinatorRequest = mock(DailyMarketDataCoordinatorRequest.class);
        DailyMarketDataPipelineRequest pipelineRequest = mock(DailyMarketDataPipelineRequest.class);
        DailyKlineSourceCheckRequest sourceCheckRequest = mock(DailyKlineSourceCheckRequest.class);
        RuntimeException startFailure = new IllegalStateException("Named parameter statuses is missing.");
        RuntimeException completionFailure = new IllegalStateException("Batch execution audit not found.");
        when(requestService.require(requestId)).thenReturn(manualRequest);
        when(requestFactory.coordinatorRequest(requestId)).thenReturn(coordinatorRequest);
        when(coordinatorRequest.pipelineRequest()).thenReturn(pipelineRequest);
        when(pipelineRequest.sourceCheckRequest()).thenReturn(sourceCheckRequest);
        when(sourceCheckRequest.scopeKey()).thenReturn("BINANCE:ALL");
        doThrow(startFailure).when(auditService).start(
            eq(executionId),
            eq("BINANCE:ALL"),
            eq(DailyMarketDataBatchTriggerType.MANUAL),
            eq(manualRequest),
            eq(now)
        );

        assertThatThrownBy(() -> listener.beforeJob(execution)).isSameAs(startFailure);
        verify(requestService, never()).markRunning(requestId);

        when(execution.getStatus()).thenReturn(BatchStatus.FAILED);
        when(execution.getFailureExceptions()).thenReturn(List.of(startFailure));
        doThrow(completionFailure).when(auditService).complete(
            executionId,
            DailyMarketDataBatchExecutionStatus.FAILED,
            now
        );

        assertThatThrownBy(() -> listener.afterJob(execution)).isSameAs(completionFailure);
        verify(requestService).complete(requestId, BatchStatus.FAILED, false, startFailure.getMessage());
    }

    @Test
    void completedExecutionWithPendingSymbolsCompletesRequestWithWarnings() {
        long requestId = 2L;
        long executionId = 20L;
        JobExecution execution = execution(requestId, executionId);
        StepExecution step = mock(StepExecution.class);
        ExecutionContext context = new ExecutionContext();
        context.putInt(BinanceBatchObservationContract.PENDING_SYMBOL_COUNT, 17);
        when(step.getExecutionContext()).thenReturn(context);
        when(execution.getStepExecutions()).thenReturn(Set.of(step));
        when(execution.getStatus()).thenReturn(BatchStatus.COMPLETED);
        when(execution.getFailureExceptions()).thenReturn(List.of());

        listener.afterJob(execution);

        verify(auditService).complete(
            executionId,
            DailyMarketDataBatchExecutionStatus.COMPLETED,
            now
        );
        verify(requestService).complete(requestId, BatchStatus.COMPLETED, true, "");
    }

    private JobExecution execution(long requestId, long executionId) {
        JobExecution execution = mock(JobExecution.class);
        JobParameters parameters = mock(JobParameters.class);
        JobInstance instance = mock(JobInstance.class);
        when(execution.getJobParameters()).thenReturn(parameters);
        when(parameters.getString(BinanceBatchObservationContract.MANUAL_REQUEST_ID))
            .thenReturn(String.valueOf(requestId));
        when(execution.getJobInstance()).thenReturn(instance);
        when(instance.getJobName()).thenReturn(BinanceBatchObservationContract.RUN_MANUAL_DAILY_PIPELINE_JOB);
        when(execution.getId()).thenReturn(executionId);
        return execution;
    }
}
