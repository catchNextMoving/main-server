package wcwdfu.weasel.batch.binance.daily.coordination;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTargetStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchTriggerType;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataTargetSelectionReason;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionTargetRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;

@Service
@RequiredArgsConstructor
public class DailyBatchExecutionAuditService {

    private static final Duration CURRENT_EXECUTION_VISIBILITY_TTL = Duration.ofHours(2);
    private final DailyMarketDataBatchExecutionRepository executionRepository;
    private final DailyMarketDataBatchExecutionTargetRepository targetRepository;
    private final DailyMarketDataRunRepository runRepository;

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void start(Long springBatchExecutionId, String scopeKey, Instant startedAt) {
        start(springBatchExecutionId, scopeKey, DailyMarketDataBatchTriggerType.AUTOMATIC, null, startedAt);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void start(
        Long springBatchExecutionId,
        String scopeKey,
        DailyMarketDataBatchTriggerType triggerType,
        DailyMarketDataManualRequest manualRequest,
        Instant startedAt
    ) {
        if (executionRepository.findBySpringBatchExecutionId(springBatchExecutionId).isPresent()) return;
        for (DailyMarketDataBatchExecution active
            : executionRepository.findAllActiveForUpdate(DailyMarketDataBatchExecutionStatus.activeStatuses())) {
            for (DailyMarketDataBatchExecutionTarget target
                : targetRepository.findAllProcessingByBatchExecutionIdForUpdate(active.getId())) {
                target.failInterrupted(startedAt);
            }
            active.markOrphaned(startedAt);
        }
        DailyMarketDataBatchExecution execution = new DailyMarketDataBatchExecution(
            springBatchExecutionId,
            scopeKey,
            triggerType,
            manualRequest,
            startedAt
        );
        execution.refreshCurrentVisibility(startedAt, CURRENT_EXECUTION_VISIBILITY_TTL);
        executionRepository.save(execution);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<LocalDate> recordTargets(
        Long springBatchExecutionId,
        List<LocalDate> targetDays,
        LocalDate requestedTargetDay,
        Instant plannedAt
    ) {
        DailyMarketDataBatchExecution execution = requireExecution(springBatchExecutionId);
        if (execution.getTargetsPlannedAt() != null) {
            return targetRepository.findAllByBatchExecutionIdOrderByTargetDayAsc(execution.getId())
                .stream()
                .map(DailyMarketDataBatchExecutionTarget::getTargetDay)
                .toList();
        }
        execution.planTargets(targetDays.size(), plannedAt);
        if (targetDays.isEmpty()) return List.of();
        Map<LocalDate, DailyMarketDataRun> runsByTargetDay = runsByTargetDay(
            targetDays,
            execution.getScopeKey()
        );
        for (LocalDate targetDay : targetDays) {
            targetRepository.save(new DailyMarketDataBatchExecutionTarget(
                execution,
                targetDay,
                runsByTargetDay.get(targetDay),
                targetDay.equals(requestedTargetDay)
                    ? DailyMarketDataTargetSelectionReason.REQUESTED
                    : DailyMarketDataTargetSelectionReason.BACKLOG
            ));
        }
        return List.copyOf(targetDays);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void startTarget(Long springBatchExecutionId, LocalDate targetDay, Instant startedAt) {
        DailyMarketDataBatchExecution execution = requireExecution(springBatchExecutionId);
        DailyMarketDataBatchExecutionTarget target = requireTarget(execution.getId(), targetDay);
        execution.startTarget(targetDay);
        execution.refreshCurrentVisibility(startedAt, CURRENT_EXECUTION_VISIBILITY_TTL);
        target.start(startedAt);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void completeTarget(
        Long springBatchExecutionId,
        LocalDate targetDay,
        Long runId,
        DailyMarketDataRunStatus status,
        Instant completedAt
    ) {
        DailyMarketDataBatchExecution execution = requireExecution(springBatchExecutionId);
        DailyMarketDataBatchExecutionTarget target = requireTarget(execution.getId(), targetDay);
        DailyMarketDataRun run = runId == null ? null : runRepository.findById(runId).orElse(null);
        if (run == null) {
            run = runRepository.findByTargetDayAndScopeKey(targetDay, execution.getScopeKey()).orElse(null);
        }
        target.complete(run, DailyMarketDataBatchExecutionTargetStatus.from(status), completedAt);
        execution.completeTarget();
        execution.refreshCurrentVisibility(completedAt, CURRENT_EXECUTION_VISIBILITY_TTL);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void complete(
        Long springBatchExecutionId,
        DailyMarketDataBatchExecutionStatus status,
        Instant completedAt
    ) {
        DailyMarketDataBatchExecution execution = requireExecution(springBatchExecutionId);
        execution.complete(status, completedAt);
        List<DailyMarketDataBatchExecutionTarget> targets = targetRepository
            .findAllByBatchExecutionIdOrderByTargetDayAsc(execution.getId());
        Map<LocalDate, DailyMarketDataRun> runsByTargetDay = runsByTargetDay(
            targets.stream().map(DailyMarketDataBatchExecutionTarget::getTargetDay).toList(),
            execution.getScopeKey()
        );
        for (DailyMarketDataBatchExecutionTarget target : targets) {
            if (target.getDailyRun() != null) continue;
            DailyMarketDataRun run = runsByTargetDay.get(target.getTargetDay());
            if (run != null) target.linkDailyRun(run);
        }
    }

    private DailyMarketDataBatchExecution requireExecution(Long springBatchExecutionId) {
        return executionRepository.findBySpringBatchExecutionId(springBatchExecutionId)
            .orElseThrow(() -> new IllegalStateException(
                "Daily batch execution audit not found. springBatchExecutionId=" + springBatchExecutionId
            ));
    }

    private DailyMarketDataBatchExecutionTarget requireTarget(Long executionId, LocalDate targetDay) {
        return targetRepository.findByExecutionAndTargetDayForUpdate(executionId, targetDay)
            .orElseThrow(() -> new IllegalStateException(
                "Daily batch execution target not found. executionId=" + executionId + ", targetDay=" + targetDay
            ));
    }

    private Map<LocalDate, DailyMarketDataRun> runsByTargetDay(
        List<LocalDate> targetDays,
        String scopeKey
    ) {
        if (targetDays.isEmpty()) return Map.of();
        return runRepository.findAllByTargetDayInAndScopeKey(targetDays, scopeKey).stream()
            .collect(Collectors.toMap(DailyMarketDataRun::getTargetDay, Function.identity()));
    }
}
