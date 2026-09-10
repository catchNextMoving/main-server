package wcwdfu.weasel.batch.binance.daily.coordination;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorRequest;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataCoordinatorResult;
import wcwdfu.weasel.batch.binance.daily.DailyMarketDataPipelineResult;
import wcwdfu.weasel.batch.binance.daily.execution.DailyMarketDataPipelineService;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;

@Service
@RequiredArgsConstructor
public class DailyMarketDataCoordinatorService {

    private static final Logger log = LoggerFactory.getLogger(DailyMarketDataCoordinatorService.class);

    private final DailyMarketDataCoordinatorPlanner planner;
    private final DailyMarketDataPipelineService pipelineService;
    private final DailyBatchExecutionAuditService executionAuditService;
    private final Clock clock;

    public List<LocalDate> plan(DailyMarketDataCoordinatorRequest request) {
        return planner.plan(request, Instant.now(clock));
    }

    public DailyMarketDataCoordinatorResult coordinate(
        DailyMarketDataCoordinatorRequest request,
        List<LocalDate> targetDays,
        Long springBatchExecutionId
    ) {
        int completedCount = 0;
        int waitingCount = 0;
        int staleCount = 0;
        int failedCount = 0;
        int retryExhaustedCount = 0;
        int expectedSymbolCount = 0;
        int completedSymbolCount = 0;
        int staleSymbolCount = 0;
        int failedSymbolCount = 0;
        int retryExhaustedSymbolCount = 0;
        int pendingSymbolCount = 0;
        int expectedFileCount = 0;
        int readyFileCount = 0;
        int missingFileCount = 0;
        int checkErrorFileCount = 0;
        int importedFileCount = 0;
        int failedFileCount = 0;
        long sourceCandleRowCount = 0;
        int aggregatedRowCount = 0;
        long generatedFeatureCount = 0;
        long affectedFeatureCount = 0;
        long skippedFeatureCount = 0;
        for (LocalDate targetDay : targetDays) {
            Instant targetStartedAt = Instant.now(clock);
            Long targetRunId = null;
            DailyMarketDataRunStatus targetStatus = DailyMarketDataRunStatus.FAILED;
            executionAuditService.startTarget(springBatchExecutionId, targetDay, targetStartedAt);
            try {
                DailyMarketDataPipelineResult result = pipelineService.run(
                    request.pipelineRequest().withTargetDay(targetDay)
                );
                targetRunId = result.runId();
                targetStatus = result.status();
                expectedSymbolCount += result.expectedSymbolCount();
                completedSymbolCount += result.completedSymbolCount();
                staleSymbolCount += result.staleSymbolCount();
                failedSymbolCount += result.failedSymbolCount();
                retryExhaustedSymbolCount += result.retryExhaustedSymbolCount();
                pendingSymbolCount += result.pendingSymbolCount();
                expectedFileCount += result.expectedFileCount();
                readyFileCount += result.readyFileCount();
                missingFileCount += result.missingFileCount();
                checkErrorFileCount += result.checkErrorFileCount();
                importedFileCount += result.importedFileCount();
                failedFileCount += result.failedFileCount();
                sourceCandleRowCount += result.sourceCandleRowCount();
                aggregatedRowCount += result.aggregatedRowCount();
                generatedFeatureCount += result.generatedFeatureCount();
                affectedFeatureCount += result.affectedFeatureCount();
                skippedFeatureCount += result.skippedFeatureCount();
                if (result.status() == DailyMarketDataRunStatus.COMPLETED) {
                    completedCount++;
                } else if (result.status() == DailyMarketDataRunStatus.STALE) {
                    staleCount++;
                } else if (result.status() == DailyMarketDataRunStatus.FAILED) {
                    failedCount++;
                } else if (result.status() == DailyMarketDataRunStatus.RETRY_EXHAUSTED) {
                    retryExhaustedCount++;
                } else {
                    waitingCount++;
                }
            } catch (RuntimeException failure) {
                failedCount++;
                log.warn(
                    "Daily coordinator target failed and will be retried later. targetDay={}, error={}",
                    targetDay,
                    failure.getMessage(),
                    failure
                );
            } finally {
                executionAuditService.completeTarget(
                    springBatchExecutionId,
                    targetDay,
                    targetRunId,
                    targetStatus,
                    Instant.now(clock)
                );
            }
        }
        return new DailyMarketDataCoordinatorResult(
            targetDays.size(),
            completedCount,
            waitingCount,
            staleCount,
            failedCount,
            retryExhaustedCount,
            expectedSymbolCount,
            completedSymbolCount,
            staleSymbolCount,
            failedSymbolCount,
            retryExhaustedSymbolCount,
            pendingSymbolCount,
            expectedFileCount,
            readyFileCount,
            missingFileCount,
            checkErrorFileCount,
            importedFileCount,
            failedFileCount,
            sourceCandleRowCount,
            aggregatedRowCount,
            generatedFeatureCount,
            affectedFeatureCount,
            skippedFeatureCount,
            targetDays
        );
    }
}
