package wcwdfu.weasel.search.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.search.infra.SearchEngineRequestException;

@Service
public class ChartSearchJobLauncher {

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
        taskExecutor.execute(() -> {
            try {
                jobService.completeWithSearchEngine(searchRequestId);
            } catch (SearchEngineRequestException exception) {
                jobService.fail(searchRequestId, exception.errorCode(), exception.userMessage());
            } catch (Exception exception) {
                jobService.fail(searchRequestId, "SEARCH_FAILED", exception.getMessage());
            }
        });
    }
}
