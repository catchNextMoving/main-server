package wcwdfu.weasel.search.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.stereotype.Service;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import wcwdfu.weasel.search.infra.SearchEngineRequestException;
import wcwdfu.weasel.search.domain.ChartSearchErrorCode;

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
                    if (!jobService.start(searchRequestId)) return;
                    jobService.completeWithSearchEngine(searchRequestId);
                } catch (SearchEngineRequestException exception) {
                    failSafely(
                        searchRequestId,
                        exception.publicErrorCode(),
                        exception.getMessage(),
                        exception
                    );
                } catch (Exception exception) {
                    failSafely(
                        searchRequestId,
                        ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR,
                        "Unexpected chart search failure.",
                        exception
                    );
                }
            });
        } catch (TaskRejectedException exception) {
            failSafely(
                searchRequestId,
                ChartSearchErrorCode.SEARCH_CAPACITY_EXCEEDED,
                "Chart search executor capacity is temporarily full.",
                exception
            );
        }
    }

    private void failSafely(
        Long searchRequestId,
        ChartSearchErrorCode errorCode,
        String errorMessage,
        Exception originalException
    ) {
        log.error(
            "Chart search job failed. searchRequestId={}, errorCode={}",
            searchRequestId,
            errorCode.name(),
            originalException
        );
        try {
            jobService.failIfActive(searchRequestId, errorCode, errorMessage);
        } catch (Exception failureException) {
            log.error(
                "Failed to persist chart search failure. searchRequestId={}, errorCode={}",
                searchRequestId,
                errorCode.name(),
                failureException
            );
        }
    }
}
