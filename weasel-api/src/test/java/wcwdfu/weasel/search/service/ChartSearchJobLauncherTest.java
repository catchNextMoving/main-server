package wcwdfu.weasel.search.service;

import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import wcwdfu.weasel.search.domain.ChartSearchErrorCode;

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
    void marksARejectedJobAsFailed() {
        TaskExecutor rejectingExecutor = task -> {
            throw new TaskRejectedException("queue full");
        };
        ChartSearchJobLauncher launcher = new ChartSearchJobLauncher(rejectingExecutor, jobService);

        launcher.launch(100L);

        verify(jobService).failIfActive(
            100L,
            ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR,
            "Search capacity is temporarily full."
        );
    }
}
