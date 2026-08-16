package wcwdfu.weasel.batch.binance.pipeline;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.dto.DailyMarketDataCoordinatorRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;

@Component
public class DailyMarketDataCoordinatorPlanner {

    private final DailyMarketDataRunRepository runRepository;

    public DailyMarketDataCoordinatorPlanner(DailyMarketDataRunRepository runRepository) {
        this.runRepository = runRepository;
    }

    @Transactional
    public List<LocalDate> plan(DailyMarketDataCoordinatorRequest request, Instant now) {
        LocalDate currentTargetDay = request.pipelineRequest().sourceCheckRequest().targetDay();
        String scopeKey = request.pipelineRequest().sourceCheckRequest().scopeKey();
        List<DailyMarketDataRun> incompleteRuns = runRepository.findIncompleteRuns(
            scopeKey,
            currentTargetDay,
            DailyMarketDataRunStatus.COMPLETED
        );
        DailyMarketDataRun currentRun = incompleteRuns.stream()
            .filter(run -> run.getTargetDay().equals(currentTargetDay))
            .findFirst()
            .orElse(null);
        boolean currentRunExists = currentRun != null || runRepository
            .findByTargetDayAndScopeKey(currentTargetDay, scopeKey)
            .isPresent();

        List<LocalDate> result = new ArrayList<>();
        int backlogLimit = currentRunExists ? request.maxRunsPerExecution() : request.maxRunsPerExecution() - 1;
        for (DailyMarketDataRun run : incompleteRuns) {
            if (run.getTargetDay().equals(currentTargetDay) || !isDue(run, now)) {
                continue;
            }
            if (result.size() >= backlogLimit) {
                break;
            }
            result.add(run.getTargetDay());
        }

        if (!currentRunExists || (currentRun != null && isDue(currentRun, now))) {
            if (result.size() == request.maxRunsPerExecution()) {
                result.remove(result.size() - 1);
            }
            result.add(currentTargetDay);
        }
        return List.copyOf(result);
    }

    private boolean isDue(DailyMarketDataRun run, Instant now) {
        if (run.getStatus() == DailyMarketDataRunStatus.STALE
            || run.getStatus() == DailyMarketDataRunStatus.RETRY_EXHAUSTED) {
            return false;
        }
        if (run.getStatus() != DailyMarketDataRunStatus.PREPARING
            && run.getStatus() != DailyMarketDataRunStatus.WAITING_SOURCE
            && run.getStatus() != DailyMarketDataRunStatus.SOURCE_NOT_READY) {
            return true;
        }
        return run.getNextSourceCheckAt() == null || !run.getNextSourceCheckAt().isAfter(now);
    }
}
