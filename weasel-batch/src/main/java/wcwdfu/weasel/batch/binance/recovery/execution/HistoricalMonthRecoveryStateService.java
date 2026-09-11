package wcwdfu.weasel.batch.binance.recovery.execution;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest;
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryResult;
import wcwdfu.weasel.batch.binance.recovery.manifest.HistoricalMonthRecoveryManifest;
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult;
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryStatus;
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryTask;
import wcwdfu.weasel.market.recovery.infra.HistoricalMonthRecoveryTaskRepository;

@Service
@RequiredArgsConstructor
public class HistoricalMonthRecoveryStateService {

    private final HistoricalMonthRecoveryTaskRepository taskRepository;
    private final Clock clock;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public HistoricalMonthRecoveryTarget claim(
        Long taskId,
        String executionToken,
        HistoricalMonthRecoveryRequest request
    ) {
        HistoricalMonthRecoveryTask task = taskRepository.findByIdForUpdate(taskId)
            .orElseThrow(() -> new IllegalArgumentException("Historical recovery task not found: " + taskId));
        Instant now = Instant.now(clock);
        if (!task.claim(executionToken, now, now.plus(request.pipelineLeaseDuration()))) return null;
        taskRepository.saveAndFlush(task);
        return new HistoricalMonthRecoveryTarget(
            task.getId(),
            task.getMarketSymbol().getId(),
            task.getMarketSymbol().getMarketType(),
            task.getMarketSymbol().getSymbol(),
            task.getTargetMonth(),
            task.getStatus()
        );
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void completeIngestion(
        Long taskId,
        String executionToken,
        HistoricalMonthRecoveryFileSummary summary,
        HistoricalMonthRecoveryRequest request
    ) {
        HistoricalMonthRecoveryTask task = locked(taskId);
        Instant now = Instant.now(clock);
        task.completeIngestion(
            executionToken,
            summary.importedFileCount(),
            summary.failedFileCount(),
            summary.sourceCandleRowCount(),
            now,
            now.plus(request.pipelineLeaseDuration())
        );
        taskRepository.saveAndFlush(task);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void completeAggregation(
        Long taskId,
        String executionToken,
        int aggregatedRowCount,
        HistoricalMonthRecoveryRequest request
    ) {
        HistoricalMonthRecoveryTask task = locked(taskId);
        Instant now = Instant.now(clock);
        task.completeAggregation(
            executionToken,
            aggregatedRowCount,
            now,
            now.plus(request.pipelineLeaseDuration())
        );
        taskRepository.saveAndFlush(task);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void completeFeatures(
        Long taskId,
        String executionToken,
        ChartWindowFeatureGenerationResult result
    ) {
        HistoricalMonthRecoveryTask task = locked(taskId);
        task.completeFeatures(
            executionToken,
            result.generatedWindowCount(),
            result.affectedRowCount(),
            result.skippedWindowCount(),
            Instant.now(clock)
        );
        taskRepository.saveAndFlush(task);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void fail(Long taskId, String executionToken, RuntimeException failure) {
        HistoricalMonthRecoveryTask task = locked(taskId);
        String message = failure.getMessage() == null || failure.getMessage().isBlank()
            ? failure.getClass().getSimpleName()
            : failure.getClass().getSimpleName() + ": " + failure.getMessage();
        task.fail(executionToken, message, Instant.now(clock));
        taskRepository.saveAndFlush(task);
    }

    public HistoricalMonthRecoveryResult result(
        HistoricalMonthRecoveryRequest request,
        HistoricalMonthRecoveryManifest manifest
    ) {
        List<HistoricalMonthRecoveryTask> tasks = taskRepository.findAllById(manifest.taskIds());
        return new HistoricalMonthRecoveryResult(
            request.targetMonth(),
            manifest.catalogSymbolCount(),
            manifest.monthSourceSymbolCount(),
            tasks.size(),
            count(tasks, HistoricalMonthRecoveryStatus.COMPLETED),
            count(tasks, HistoricalMonthRecoveryStatus.FAILED),
            count(tasks, HistoricalMonthRecoveryStatus.SOURCE_INCOMPLETE),
            tasks.stream().mapToInt(HistoricalMonthRecoveryTask::getImportedFileCount).sum(),
            tasks.stream().mapToLong(HistoricalMonthRecoveryTask::getSourceCandleRowCount).sum(),
            tasks.stream().mapToInt(HistoricalMonthRecoveryTask::getAggregatedRowCount).sum(),
            tasks.stream().mapToLong(HistoricalMonthRecoveryTask::getGeneratedFeatureCount).sum(),
            tasks.stream().mapToLong(HistoricalMonthRecoveryTask::getAffectedFeatureCount).sum(),
            tasks.stream().mapToLong(HistoricalMonthRecoveryTask::getSkippedFeatureCount).sum()
        );
    }

    private HistoricalMonthRecoveryTask locked(Long taskId) {
        return taskRepository.findByIdForUpdate(taskId)
            .orElseThrow(() -> new IllegalArgumentException("Historical recovery task not found: " + taskId));
    }

    private int count(List<HistoricalMonthRecoveryTask> tasks, HistoricalMonthRecoveryStatus status) {
        return (int) tasks.stream().filter(task -> task.getStatus() == status).count();
    }
}
