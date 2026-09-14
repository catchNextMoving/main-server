package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.ConnectException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.web.client.ResourceAccessException;
import wcwdfu.weasel.search.domain.ChartSearchErrorCode;
import wcwdfu.weasel.search.infra.SearchEngineRequestException;

@ExtendWith(OutputCaptureExtension.class)
class ChartSearchJobLauncherTest {

    private final ChartSearchJobService jobService = org.mockito.Mockito.mock(ChartSearchJobService.class);

    @Test
    void startsAndRunsAnAcceptedJob() {
        TaskExecutor directExecutor = Runnable::run;
        ChartSearchJobLauncher launcher = new ChartSearchJobLauncher(directExecutor, jobService);
        when(jobService.start(100L)).thenReturn(true);

        launcher.launch(100L);

        verify(jobService).start(100L);
        verify(jobService).completeWithSearchEngine(100L);
    }

    @Test
    void doesNotRunAJobThatCouldNotTransitionToRunning() {
        TaskExecutor directExecutor = Runnable::run;
        ChartSearchJobLauncher launcher = new ChartSearchJobLauncher(directExecutor, jobService);
        when(jobService.start(100L)).thenReturn(false);

        launcher.launch(100L);

        verify(jobService, never()).completeWithSearchEngine(100L);
    }

    @Test
    void marksARejectedJobAsCapacityFailure() {
        TaskExecutor rejectingExecutor = task -> {
            throw new TaskRejectedException("queue full");
        };
        ChartSearchJobLauncher launcher = new ChartSearchJobLauncher(rejectingExecutor, jobService);

        launcher.launch(100L);

        verify(jobService).failIfActive(
            100L,
            ChartSearchErrorCode.SEARCH_CAPACITY_EXCEEDED,
            "Chart search executor capacity is temporarily full."
        );
    }

    @Test
    void immediatelyFailsAndLogsAStartedJobWhenSearchEngineIsUnavailable(CapturedOutput output) {
        TaskExecutor directExecutor = Runnable::run;
        ChartSearchJobLauncher launcher = new ChartSearchJobLauncher(directExecutor, jobService);
        SearchEngineRequestException exception = SearchEngineRequestException.unavailable(
            new ResourceAccessException("I/O error", new ConnectException("Connection refused"))
        );
        when(jobService.start(100L)).thenReturn(true);
        doThrow(exception).when(jobService).completeWithSearchEngine(100L);

        launcher.launch(100L);

        verify(jobService).failIfActive(
            100L,
            ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE,
            "Search engine is unavailable."
        );
        assertThat(output).contains(
            "Chart search job failed. searchRequestId=100, errorCode=SEARCH_ENGINE_UNAVAILABLE",
            "SearchEngineRequestException"
        );
    }

    @Test
    void doesNotPersistRawUnexpectedExceptionMessages() {
        TaskExecutor directExecutor = Runnable::run;
        ChartSearchJobLauncher launcher = new ChartSearchJobLauncher(directExecutor, jobService);
        when(jobService.start(100L)).thenReturn(true);
        doThrow(new IllegalStateException("http://internal-host.example:8000 raw failure detail"))
            .when(jobService).completeWithSearchEngine(100L);

        launcher.launch(100L);

        verify(jobService).failIfActive(
            100L,
            ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR,
            "Unexpected chart search failure."
        );
    }
}
