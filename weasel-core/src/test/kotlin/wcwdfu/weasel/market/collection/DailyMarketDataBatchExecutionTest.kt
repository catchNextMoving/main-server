package wcwdfu.weasel.market.collection

import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStage
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTargetStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataTargetSelectionReason

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import wcwdfu.weasel.market.collection.domain.*
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class DailyMarketDataBatchExecutionTest {
    @Test
    fun plannedTargetHasNoStartTimeUntilExecutionBegins() {
        val startedAt = Instant.parse("2026-08-17T00:00:00Z")
        val target = DailyMarketDataBatchExecutionTarget(
            DailyMarketDataBatchExecution(101L, "scope", startedAt),
            LocalDate.of(2026, 8, 16), null, DailyMarketDataTargetSelectionReason.REQUESTED
        )

        Assertions.assertThat(target.status).isEqualTo(DailyMarketDataBatchExecutionTargetStatus.PLANNED)
        Assertions.assertThat(target.getStartedAt()).isNull()

        target.start(startedAt)

        Assertions.assertThat(target.getStartedAt()).isEqualTo(startedAt)
    }

    @Test
    fun currentVisibilityUsesMilestoneActivityWithoutPeriodicHeartbeat() {
        val activityAt = Instant.parse("2026-08-17T00:00:00Z")
        val execution = DailyMarketDataBatchExecution(
            101L,
            "scope",
            activityAt
        )

        execution.refreshCurrentVisibility(activityAt, Duration.ofHours(2))

        Assertions.assertThat(execution.lastActivityAt).isEqualTo(activityAt)
        Assertions.assertThat(execution.visibleUntil).isEqualTo(activityAt.plus(Duration.ofHours(2)))
    }

    @Test
    fun completionStoresWholeJobDuration() {
        val execution = DailyMarketDataBatchExecution(
            101L,
            "scope",
            Instant.parse("2026-08-17T00:00:00Z")
        )

        execution.complete(
            DailyMarketDataBatchExecutionStatus.COMPLETED,
            Instant.parse("2026-08-17T00:14:32Z")
        )

        Assertions.assertThat<DailyMarketDataBatchExecutionStatus?>(execution.status).isEqualTo(
            DailyMarketDataBatchExecutionStatus.COMPLETED
        )
        Assertions.assertThat(execution.completedAt).isEqualTo(Instant.parse("2026-08-17T00:14:32Z"))
        Assertions.assertThat(execution.durationMs).isEqualTo(872000L)
    }

    @Test
    fun targetProgressIsTrackedIndependentlyFromWholeJobTiming() {
        val execution = DailyMarketDataBatchExecution(
            101L,
            "scope",
            Instant.parse("2026-08-17T00:00:00Z")
        )
        val targetDay = LocalDate.of(2026, 8, 16)

        execution.planTargets(2, Instant.parse("2026-08-17T00:00:01Z"))
        execution.startTarget(targetDay)
        execution.completeTarget()

        Assertions.assertThat<DailyMarketDataBatchExecutionStage?>(execution.currentStage)
            .isEqualTo(DailyMarketDataBatchExecutionStage.COORDINATING)
        Assertions.assertThat(execution.currentTargetDay).isNull()
        Assertions.assertThat(execution.plannedTargetCount).isEqualTo(2)
        Assertions.assertThat(execution.completedTargetCount).isEqualTo(1)
    }

    @Test
    fun executionTargetRejectsRunFromAnotherScope() {
        val targetDay = LocalDate.of(2026, 8, 16)
        val execution = DailyMarketDataBatchExecution(
            101L,
            "BINANCE:ALL",
            Instant.parse("2026-08-17T00:00:00Z")
        )
        val anotherScopeRun = DailyMarketDataRun(
            targetDay,
            "BINANCE:SPOT",
            3,
            6,
            3,
            3
        )

        Assertions.assertThatThrownBy(ThrowingCallable {
            DailyMarketDataBatchExecutionTarget(
                execution,
                targetDay,
                anotherScopeRun,
                DailyMarketDataTargetSelectionReason.REQUESTED
            )
        }).isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("scope")
    }

    @Test
    fun interruptedProcessingTargetIsClosedAsFailed() {
        val executionStartedAt = Instant.parse("2026-08-17T00:00:00Z")
        val targetStartedAt = Instant.parse("2026-08-17T00:00:10Z")
        val detectedAt = Instant.parse("2026-08-17T00:05:10Z")
        val execution = DailyMarketDataBatchExecution(
            101L,
            "BINANCE:ALL",
            executionStartedAt
        )
        val target = DailyMarketDataBatchExecutionTarget(
            execution,
            LocalDate.of(2026, 8, 16),
            null,
            DailyMarketDataTargetSelectionReason.REQUESTED
        )
        target.start(targetStartedAt)

        target.failInterrupted(detectedAt)

        Assertions.assertThat<DailyMarketDataBatchExecutionTargetStatus?>(target.status).isEqualTo(
            DailyMarketDataBatchExecutionTargetStatus.FAILED
        )
        Assertions.assertThat(target.completedAt).isEqualTo(detectedAt)
        Assertions.assertThat(target.durationMs).isEqualTo(300000L)
    }
}
