package wcwdfu.weasel.search.service;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;

@Service
public class ChartSearchJobLauncher {

    private final TaskExecutor taskExecutor;
    private final ChartSearchJobService jobService;
    private final long mockDelayMillis;

    public ChartSearchJobLauncher(
        @Qualifier("chartSearchTaskExecutor") TaskExecutor taskExecutor,
        ChartSearchJobService jobService,
        @Value("${app.search.mock-delay-ms:500}") long mockDelayMillis
    ) {
        this.taskExecutor = taskExecutor;
        this.jobService = jobService;
        this.mockDelayMillis = mockDelayMillis;
    }

    public void launch(Long searchRequestId) {
        taskExecutor.execute(() -> {
            try {
                delayForMock();
                jobService.completeWithMockResults(searchRequestId);
            } catch (Exception exception) {
                jobService.fail(searchRequestId, "SEARCH_FAILED", exception.getMessage());
            }
        });
    }

    private void delayForMock() throws InterruptedException {
        if (mockDelayMillis > 0) {
            Thread.sleep(mockDelayMillis);
        }
    }
}
