package wcwdfu.weasel.batch.binance.daily.job;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.core.env.Environment;
import wcwdfu.weasel.batch.binance.daily.coordination.DailyBatchExecutionAuditService;
import wcwdfu.weasel.batch.binance.manual.ManualBatchRequestService;

class DailyBatchExecutionListenerIsolationTest {

    @Test
    void automaticListenerIgnoresManualExecutionsEvenWhenRegisteredGlobally() {
        DailyBatchExecutionAuditService auditService = mock(DailyBatchExecutionAuditService.class);
        DailyBatchExecutionListener listener = new DailyBatchExecutionListener(
            auditService,
            mock(Environment.class),
            Clock.systemUTC()
        );
        JobExecution execution = mock(JobExecution.class);
        JobParameters parameters = mock(JobParameters.class);
        when(execution.getJobParameters()).thenReturn(parameters);
        when(parameters.getString("manualRequestId")).thenReturn("10");

        listener.beforeJob(execution);
        listener.afterJob(execution);

        verifyNoInteractions(auditService);
    }

    @Test
    void manualListenerIgnoresAutomaticExecutionsEvenWhenRegisteredGlobally() {
        DailyBatchExecutionAuditService auditService = mock(DailyBatchExecutionAuditService.class);
        ManualBatchRequestService requestService = mock(ManualBatchRequestService.class);
        ManualDailyBatchExecutionListener listener = new ManualDailyBatchExecutionListener(
            auditService,
            requestService,
            mock(ManualDailyBatchRequestFactory.class),
            Clock.systemUTC()
        );
        JobExecution execution = mock(JobExecution.class);
        JobParameters parameters = mock(JobParameters.class);
        when(execution.getJobParameters()).thenReturn(parameters);
        when(parameters.getString("manualRequestId")).thenReturn(null);

        listener.beforeJob(execution);
        listener.afterJob(execution);

        verifyNoInteractions(auditService, requestService);
    }
}
