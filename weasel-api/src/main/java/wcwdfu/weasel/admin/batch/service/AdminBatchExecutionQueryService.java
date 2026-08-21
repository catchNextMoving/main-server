package wcwdfu.weasel.admin.batch.service;

import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.pageRequest;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.pagination;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionTargetSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.CurrentBatchExecution;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionTargetRepository;

@Service
public class AdminBatchExecutionQueryService {

    private static final ZoneId EXECUTION_ZONE = ZoneId.of("Asia/Seoul");
    private final DailyMarketDataBatchExecutionRepository executionRepository;
    private final DailyMarketDataBatchExecutionTargetRepository targetRepository;
    private final Clock clock;

    public AdminBatchExecutionQueryService(
        DailyMarketDataBatchExecutionRepository executionRepository,
        DailyMarketDataBatchExecutionTargetRepository targetRepository,
        Clock clock
    ) {
        this.executionRepository = executionRepository;
        this.targetRepository = targetRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public BatchExecutionPage executions(LocalDate executedOn, int page, int size) {
        PageRequest pageable = pageRequest(page, size);
        Page<DailyMarketDataBatchExecution> result;
        if (executedOn == null) {
            result = executionRepository.findAllByOrderByStartedAtDescIdDesc(pageable);
        } else {
            Instant startedAt = executedOn.atStartOfDay(EXECUTION_ZONE).toInstant();
            Instant endedAt = executedOn.plusDays(1).atStartOfDay(EXECUTION_ZONE).toInstant();
            result = executionRepository
                .findAllByStartedAtGreaterThanEqualAndStartedAtLessThanOrderByStartedAtDescIdDesc(
                    startedAt,
                    endedAt,
                    pageable
                );
        }
        Map<Long, List<DailyMarketDataBatchExecutionTarget>> targets = targetsByExecutionId(result.getContent());
        return new BatchExecutionPage(
            result.getContent().stream()
                .map(execution -> summary(execution, targets.getOrDefault(execution.getId(), List.of())))
                .toList(),
            pagination(result, page, size)
        );
    }

    @Transactional(readOnly = true)
    public CurrentBatchExecution currentExecution() {
        DailyMarketDataBatchExecution execution = executionRepository
            .findFirstByStatusInAndVisibleUntilAfterOrderByStartedAtDescIdDesc(
                DailyMarketDataBatchExecutionStatus.activeStatuses(),
                Instant.now(clock)
            )
            .orElse(null);
        if (execution == null) return new CurrentBatchExecution(null);
        return new CurrentBatchExecution(summary(
            execution,
            targetRepository.findAllByBatchExecutionIdOrderByTargetDayAsc(execution.getId())
        ));
    }

    @Transactional(readOnly = true)
    public BatchExecutionSummary findBySpringBatchExecutionId(Long springBatchExecutionId) {
        return executionRepository.findBySpringBatchExecutionId(springBatchExecutionId)
            .map(execution -> summary(
                execution,
                targetRepository.findAllByBatchExecutionIdOrderByTargetDayAsc(execution.getId())
            ))
            .orElse(null);
    }

    private Map<Long, List<DailyMarketDataBatchExecutionTarget>> targetsByExecutionId(
        List<DailyMarketDataBatchExecution> executions
    ) {
        List<Long> executionIds = executions.stream().map(DailyMarketDataBatchExecution::getId).toList();
        if (executionIds.isEmpty()) return Map.of();
        return targetRepository.findAllByBatchExecutionIdInOrderByTargetDayAsc(executionIds).stream()
            .collect(java.util.stream.Collectors.groupingBy(
                target -> target.getBatchExecution().getId(),
                LinkedHashMap::new,
                java.util.stream.Collectors.toList()
            ));
    }

    private BatchExecutionSummary summary(
        DailyMarketDataBatchExecution execution,
        List<DailyMarketDataBatchExecutionTarget> targets
    ) {
        return new BatchExecutionSummary(
            execution.getSpringBatchExecutionId(),
            execution.getTriggerType().name(),
            execution.getManualRequest() == null ? null : execution.getManualRequest().getId(),
            execution.getScopeKey(),
            execution.getStatus().name(),
            execution.getCurrentStage() == null ? null : execution.getCurrentStage().name(),
            execution.getCurrentTargetDay(),
            execution.getPlannedTargetCount(),
            execution.getCompletedTargetCount(),
            execution.getStartedAt(),
            execution.getCompletedAt(),
            execution.getDurationMs(),
            targets.stream().map(this::targetSummary).toList()
        );
    }

    private BatchExecutionTargetSummary targetSummary(DailyMarketDataBatchExecutionTarget target) {
        return new BatchExecutionTargetSummary(
            target.getTargetDay(),
            target.getDailyRun() == null ? null : target.getDailyRun().getId(),
            target.getStatus().name(),
            target.getSelectionReason().name(),
            target.getStartedAt(),
            target.getCompletedAt(),
            target.getDurationMs()
        );
    }

}
