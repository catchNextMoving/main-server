package wcwdfu.weasel.batch.binance.recovery.job;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.infrastructure.item.ExecutionContext;
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService;
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract;

class ManualMonthlyRecoveryExecutionListenerTest {

    private final ManualBatchRequestService service = mock(ManualBatchRequestService.class);
    private final ManualMonthlyRecoveryExecutionListener listener = new ManualMonthlyRecoveryExecutionListener(service);

    @Test
    void successfulExecutionUpdatesRequestLifecycle() {
        var execution = execution("runHistoricalMonthRecoveryJob", "41");
        when(execution.getStatus()).thenReturn(BatchStatus.COMPLETED);

        listener.beforeJob(execution);
        listener.afterJob(execution);

        verify(service).markRunning(41L);
        verify(service).complete(41L, BatchStatus.COMPLETED, false, "");
    }

    @ParameterizedTest
    @ValueSource(strings = {"failedTaskCount", "sourceIncompleteTaskCount"})
    void isolatedTaskProblemsCompleteWithWarnings(String metric) {
        var execution = execution("runHistoricalMonthRecoveryJob", "41");
        var step = mock(StepExecution.class);
        var context = new ExecutionContext();
        context.putInt(metric, 1);
        when(step.getExecutionContext()).thenReturn(context);
        when(execution.getStepExecutions()).thenReturn(Set.of(step));
        when(execution.getStatus()).thenReturn(BatchStatus.COMPLETED);

        listener.afterJob(execution);

        verify(service).complete(41L, BatchStatus.COMPLETED, true, "");
    }

    @Test
    void fatalFailureIsRecorded() {
        var execution = execution("runHistoricalMonthRecoveryJob", "41");
        when(execution.getStatus()).thenReturn(BatchStatus.FAILED);
        when(execution.getFailureExceptions()).thenReturn(List.of(new IllegalStateException("archive unavailable")));

        listener.afterJob(execution);

        verify(service).complete(41L, BatchStatus.FAILED, false, "archive unavailable");
    }

    @Test
    void cliRecoveryAndDailyJobsDoNotUpdateMonthlyRequestLifecycle() {
        for (var execution : List.of(
            execution("runHistoricalMonthRecoveryJob", null), execution("runManualDailyMarketDataPipelineJob", "41")
        )) {
            listener.beforeJob(execution);
            listener.afterJob(execution);
        }
        verifyNoInteractions(service);
    }

    private JobExecution execution(String jobName, String requestId) {
        var execution = mock(JobExecution.class);
        var instance = mock(JobInstance.class);
        when(instance.getJobName()).thenReturn(jobName);
        when(execution.getJobInstance()).thenReturn(instance);
        var builder = new JobParametersBuilder();
        if (requestId != null) builder.addString(BinanceBatchObservationContract.MANUAL_REQUEST_ID, requestId);
        when(execution.getJobParameters()).thenReturn(builder.toJobParameters());
        when(execution.getStepExecutions()).thenReturn(Set.of());
        when(execution.getFailureExceptions()).thenReturn(List.of());
        return execution;
    }
}
