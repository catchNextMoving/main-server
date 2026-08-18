package wcwdfu.weasel.market.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStage;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTargetStatus;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataTargetSelectionReason;

class DailyMarketDataBatchExecutionTest {

    @Test
    void currentVisibilityUsesMilestoneActivityWithoutPeriodicHeartbeat() {
        Instant activityAt = Instant.parse("2026-08-17T00:00:00Z");
        DailyMarketDataBatchExecution execution = new DailyMarketDataBatchExecution(
            101L,
            "scope",
            activityAt
        );

        execution.refreshCurrentVisibility(activityAt, Duration.ofHours(2));

        assertThat(execution.getLastActivityAt()).isEqualTo(activityAt);
        assertThat(execution.getVisibleUntil()).isEqualTo(activityAt.plus(Duration.ofHours(2)));
    }

    @Test
    void completionStoresWholeJobDuration() {
        DailyMarketDataBatchExecution execution = new DailyMarketDataBatchExecution(
            101L,
            "scope",
            Instant.parse("2026-08-17T00:00:00Z")
        );

        execution.complete(
            DailyMarketDataBatchExecutionStatus.COMPLETED,
            Instant.parse("2026-08-17T00:14:32Z")
        );

        assertThat(execution.getStatus()).isEqualTo(DailyMarketDataBatchExecutionStatus.COMPLETED);
        assertThat(execution.getCompletedAt()).isEqualTo(Instant.parse("2026-08-17T00:14:32Z"));
        assertThat(execution.getDurationMs()).isEqualTo(872_000L);
    }

    @Test
    void targetProgressIsTrackedIndependentlyFromWholeJobTiming() {
        DailyMarketDataBatchExecution execution = new DailyMarketDataBatchExecution(
            101L,
            "scope",
            Instant.parse("2026-08-17T00:00:00Z")
        );
        LocalDate targetDay = LocalDate.of(2026, 8, 16);

        execution.planTargets(2, Instant.parse("2026-08-17T00:00:01Z"));
        execution.startTarget(targetDay);
        execution.completeTarget();

        assertThat(execution.getCurrentStage())
            .isEqualTo(DailyMarketDataBatchExecutionStage.COORDINATING);
        assertThat(execution.getCurrentTargetDay()).isNull();
        assertThat(execution.getPlannedTargetCount()).isEqualTo(2);
        assertThat(execution.getCompletedTargetCount()).isEqualTo(1);
    }

    @Test
    void executionTargetRejectsRunFromAnotherScope() {
        LocalDate targetDay = LocalDate.of(2026, 8, 16);
        DailyMarketDataBatchExecution execution = new DailyMarketDataBatchExecution(
            101L,
            "BINANCE:ALL",
            Instant.parse("2026-08-17T00:00:00Z")
        );
        DailyMarketDataRun anotherScopeRun = new DailyMarketDataRun(
            targetDay,
            "BINANCE:SPOT",
            3,
            6,
            3,
            3
        );

        assertThatThrownBy(() -> new DailyMarketDataBatchExecutionTarget(
            execution,
            targetDay,
            anotherScopeRun,
            DailyMarketDataTargetSelectionReason.REQUESTED
        )).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("scope");
    }

    @Test
    void interruptedProcessingTargetIsClosedAsFailed() {
        Instant executionStartedAt = Instant.parse("2026-08-17T00:00:00Z");
        Instant targetStartedAt = Instant.parse("2026-08-17T00:00:10Z");
        Instant detectedAt = Instant.parse("2026-08-17T00:05:10Z");
        DailyMarketDataBatchExecution execution = new DailyMarketDataBatchExecution(
            101L,
            "BINANCE:ALL",
            executionStartedAt
        );
        DailyMarketDataBatchExecutionTarget target = new DailyMarketDataBatchExecutionTarget(
            execution,
            LocalDate.of(2026, 8, 16),
            null,
            DailyMarketDataTargetSelectionReason.REQUESTED
        );
        target.start(targetStartedAt);

        target.failInterrupted(detectedAt);

        assertThat(target.getStatus()).isEqualTo(DailyMarketDataBatchExecutionTargetStatus.FAILED);
        assertThat(target.getCompletedAt()).isEqualTo(detectedAt);
        assertThat(target.getDurationMs()).isEqualTo(300_000L);
    }
}
