package wcwdfu.weasel.search.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import wcwdfu.weasel.search.infra.SearchEngineRequestException;

@Service
public class ChartSearchJobLauncher {

    private static final Logger log = LoggerFactory.getLogger(ChartSearchJobLauncher.class);

    private final TaskExecutor taskExecutor;
    private final ChartSearchJobService jobService;

    public ChartSearchJobLauncher(
        @Qualifier("chartSearchTaskExecutor") TaskExecutor taskExecutor,
        ChartSearchJobService jobService
    ) {
        this.taskExecutor = taskExecutor;
        this.jobService = jobService;
    }

    public void launch(Long searchRequestId) {
        try {
            taskExecutor.execute(() -> {
                try {
                    if (!jobService.start(searchRequestId)) {
                        return;
                    }
                    jobService.completeWithSearchEngine(searchRequestId);
                } catch (SearchEngineRequestException exception) {
                    failSafely(searchRequestId, exception.errorCode(), exception.userMessage());
                } catch (Exception exception) {
                    failSafely(searchRequestId, "SEARCH_FAILED", exception.getMessage());
                }
            });
        } catch (TaskRejectedException exception) {
            failSafely(
                searchRequestId,
                "SEARCH_QUEUE_REJECTED",
                "Search capacity is temporarily full."
            );
        }
    }

    private void failSafely(Long searchRequestId, String errorCode, String errorMessage) {
        try {
            jobService.failIfActive(searchRequestId, errorCode, errorMessage);
        } catch (Exception failureException) {
            log.error(
                "Failed to persist chart search failure. searchRequestId={}, originalErrorCode={}",
                searchRequestId,
                errorCode,
                failureException
            );
        }
    }
}
