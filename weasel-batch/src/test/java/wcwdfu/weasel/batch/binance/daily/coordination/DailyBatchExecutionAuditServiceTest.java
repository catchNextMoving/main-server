package wcwdfu.weasel.batch.binance.daily.coordination;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTargetStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionTargetRepository;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository;

class DailyBatchExecutionAuditServiceTest {

    private final DailyMarketDataBatchExecutionRepository executionRepository =
        mock(DailyMarketDataBatchExecutionRepository.class);
    private final DailyMarketDataBatchExecutionTargetRepository targetRepository =
        mock(DailyMarketDataBatchExecutionTargetRepository.class);
    private final DailyMarketDataRunRepository runRepository = mock(DailyMarketDataRunRepository.class);
    private final DailyBatchExecutionAuditService service = new DailyBatchExecutionAuditService(
        executionRepository,
        targetRepository,
        runRepository
    );

    @Test
    void newExecutionClosesAnOrphanedActiveAuditRow() {
        Instant previousStartedAt = Instant.parse("2026-08-16T20:00:00Z");
        Instant detectedAt = Instant.parse("2026-08-17T00:00:00Z");
        DailyMarketDataBatchExecution orphan = new DailyMarketDataBatchExecution(
            100L, "scope", previousStartedAt
        );
        ReflectionTestUtils.setField(orphan, "id", 9L);
        orphan.refreshCurrentVisibility(previousStartedAt, java.time.Duration.ofHours(2));
        DailyMarketDataBatchExecutionTarget orphanTarget = new DailyMarketDataBatchExecutionTarget(
            orphan,
            LocalDate.of(2026, 8, 16),
            null,
            wcwdfu.weasel.market.collection.domain.DailyMarketDataTargetSelectionReason.REQUESTED
        );
        orphanTarget.start(previousStartedAt.plusSeconds(10));
        when(executionRepository.findBySpringBatchExecutionId(101L)).thenReturn(Optional.empty());
        when(executionRepository.findAllActiveForUpdate(List.of(
            DailyMarketDataBatchExecutionStatus.STARTING,
            DailyMarketDataBatchExecutionStatus.STARTED,
            DailyMarketDataBatchExecutionStatus.STOPPING
        ))).thenReturn(List.of(orphan));
        when(targetRepository.findAllProcessingByBatchExecutionIdForUpdate(9L))
            .thenReturn(List.of(orphanTarget));

        service.start(101L, "scope", detectedAt);

        assertThat(orphan.getStatus()).isEqualTo(DailyMarketDataBatchExecutionStatus.FAILED);
        assertThat(orphan.getCompletedAt()).isEqualTo(detectedAt);
        assertThat(orphanTarget.getStatus()).isEqualTo(DailyMarketDataBatchExecutionTargetStatus.FAILED);
        assertThat(orphanTarget.getCompletedAt()).isEqualTo(detectedAt);
        assertThat(orphanTarget.getDurationMs()).isEqualTo(14_390_000L);
        ArgumentCaptor<DailyMarketDataBatchExecution> captor =
            ArgumentCaptor.forClass(DailyMarketDataBatchExecution.class);
        verify(executionRepository).save(captor.capture());
        assertThat(captor.getValue().getSpringBatchExecutionId()).isEqualTo(101L);
        assertThat(captor.getValue().getVisibleUntil()).isAfter(detectedAt);
    }

    @Test
    void recordsPlannedDateAndCompletesWholeJobTiming() {
        LocalDate targetDay = LocalDate.of(2026, 8, 16);
        Instant startedAt = Instant.parse("2026-08-17T00:00:00Z");
        Instant completedAt = Instant.parse("2026-08-17T00:11:45Z");
        DailyMarketDataBatchExecution execution = new DailyMarketDataBatchExecution(101L, "scope", startedAt);
        ReflectionTestUtils.setField(execution, "id", 10L);
        DailyMarketDataRun run = new DailyMarketDataRun(targetDay, "scope", 3, 6, 3, 3);
        ReflectionTestUtils.setField(run, "id", 20L);
        when(executionRepository.findBySpringBatchExecutionId(101L)).thenReturn(Optional.of(execution));
        when(runRepository.findAllByTargetDayInAndScopeKey(List.of(targetDay), "scope"))
            .thenReturn(List.of(run));

        service.recordTargets(101L, List.of(targetDay), targetDay, startedAt);

        ArgumentCaptor<DailyMarketDataBatchExecutionTarget> targetCaptor =
            ArgumentCaptor.forClass(DailyMarketDataBatchExecutionTarget.class);
        verify(targetRepository).save(targetCaptor.capture());
        assertThat(targetCaptor.getValue().getDailyRun()).isSameAs(run);
        assertThat(targetCaptor.getValue().getSelectionReason().name()).isEqualTo("REQUESTED");
        assertThat(execution.getPlannedTargetCount()).isEqualTo(1);
        when(targetRepository.findAllByBatchExecutionIdOrderByTargetDayAsc(10L))
            .thenReturn(List.of(targetCaptor.getValue()));
        List<LocalDate> reusedTargets = service.recordTargets(
            101L,
            List.of(targetDay.minusDays(1)),
            targetDay.minusDays(1),
            startedAt.plusSeconds(5)
        );
        assertThat(reusedTargets).containsExactly(targetDay);
        verify(targetRepository, times(1)).save(targetCaptor.getValue());
        when(targetRepository.findByExecutionAndTargetDayForUpdate(10L, targetDay))
            .thenReturn(Optional.of(targetCaptor.getValue()));
        when(runRepository.findById(20L)).thenReturn(Optional.of(run));

        service.startTarget(101L, targetDay, startedAt.plusSeconds(10));
        service.completeTarget(
            101L,
            targetDay,
            20L,
            DailyMarketDataRunStatus.COMPLETED,
            startedAt.plusSeconds(610)
        );

        assertThat(targetCaptor.getValue().getStatus())
            .isEqualTo(DailyMarketDataBatchExecutionTargetStatus.COMPLETED);
        assertThat(targetCaptor.getValue().getDurationMs()).isEqualTo(600_000L);
        assertThat(execution.getCompletedTargetCount()).isEqualTo(1);
        service.complete(101L, DailyMarketDataBatchExecutionStatus.COMPLETED, completedAt);

        assertThat(execution.getStatus()).isEqualTo(DailyMarketDataBatchExecutionStatus.COMPLETED);
        assertThat(execution.getDurationMs()).isEqualTo(705_000L);
    }
}
