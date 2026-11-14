package wcwdfu.weasel.batch.binance.daily.coordination

import java.util.Optional
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTargetStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.market.collection.domain.*
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionTargetRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.*

class DailyBatchExecutionAuditServiceTest {
    private val executionRepository: DailyMarketDataBatchExecutionRepository =
        Mockito.mock<DailyMarketDataBatchExecutionRepository>(
            DailyMarketDataBatchExecutionRepository::class.java
        )
    private val targetRepository: DailyMarketDataBatchExecutionTargetRepository =
        Mockito.mock<DailyMarketDataBatchExecutionTargetRepository>(
            DailyMarketDataBatchExecutionTargetRepository::class.java
        )
    private val runRepository: DailyMarketDataRunRepository = Mockito.mock<DailyMarketDataRunRepository>(
        DailyMarketDataRunRepository::class.java
    )
    private val service = DailyBatchExecutionAuditService(
        executionRepository,
        targetRepository,
        runRepository
    )

    @Test
    fun newExecutionClosesAnOrphanedActiveAuditRow() {
        val previousStartedAt = Instant.parse("2026-08-16T20:00:00Z")
        val detectedAt = Instant.parse("2026-08-17T00:00:00Z")
        val orphan = DailyMarketDataBatchExecution(
            100L, "scope", previousStartedAt
        )
        ReflectionTestUtils.setField(orphan, "id", 9L)
        orphan.refreshCurrentVisibility(previousStartedAt, Duration.ofHours(2))
        val orphanTarget = DailyMarketDataBatchExecutionTarget(
            orphan,
            LocalDate.of(2026, 8, 16),
            null,
            DailyMarketDataTargetSelectionReason.REQUESTED
        )
        orphanTarget.start(previousStartedAt.plusSeconds(10))
        org.mockito.kotlin.whenever(executionRepository.findBySpringBatchExecutionId(101L))
            .thenReturn(
                Optional.empty<DailyMarketDataBatchExecution>()
            )
        org.mockito.kotlin.whenever(
            executionRepository.findAllActiveForUpdate(
                java.util.List.of<DailyMarketDataBatchExecutionStatus>(
                    DailyMarketDataBatchExecutionStatus.STARTING,
                    DailyMarketDataBatchExecutionStatus.STARTED,
                    DailyMarketDataBatchExecutionStatus.STOPPING
                )
            )
        ).thenReturn(java.util.List.of<DailyMarketDataBatchExecution>(orphan))
        org.mockito.kotlin.whenever(
            targetRepository.findAllProcessingByBatchExecutionIdForUpdate(
                9L
            )
        )
            .thenReturn(java.util.List.of<DailyMarketDataBatchExecutionTarget>(orphanTarget))

        service.start(101L, "scope", detectedAt)

        Assertions.assertThat<DailyMarketDataBatchExecutionStatus?>(orphan.status).isEqualTo(
            DailyMarketDataBatchExecutionStatus.FAILED
        )
        Assertions.assertThat(orphan.completedAt).isEqualTo(detectedAt)
        Assertions.assertThat<DailyMarketDataBatchExecutionTargetStatus?>(orphanTarget.status).isEqualTo(
            DailyMarketDataBatchExecutionTargetStatus.FAILED
        )
        Assertions.assertThat(orphanTarget.completedAt).isEqualTo(detectedAt)
        Assertions.assertThat(orphanTarget.durationMs).isEqualTo(14390000L)
        val captor =
            org.mockito.kotlin.argumentCaptor<DailyMarketDataBatchExecution>()
        Mockito.verify<DailyMarketDataBatchExecutionRepository>(executionRepository)
            .save<DailyMarketDataBatchExecution>(captor.capture())
        Assertions.assertThat(captor.lastValue.springBatchExecutionId).isEqualTo(101L)
        Assertions.assertThat(captor.lastValue.visibleUntil).isAfter(detectedAt)
    }

    @Test
    fun recordsPlannedDateAndCompletesWholeJobTiming() {
        val targetDay = LocalDate.of(2026, 8, 16)
        val startedAt = Instant.parse("2026-08-17T00:00:00Z")
        val completedAt = Instant.parse("2026-08-17T00:11:45Z")
        val execution = DailyMarketDataBatchExecution(101L, "scope", startedAt)
        ReflectionTestUtils.setField(execution, "id", 10L)
        val run = DailyMarketDataRun(targetDay, "scope", 3, 6, 3, 3)
        ReflectionTestUtils.setField(run, "id", 20L)
        org.mockito.kotlin.whenever(executionRepository.findBySpringBatchExecutionId(101L))
            .thenReturn(
                Optional.of<DailyMarketDataBatchExecution>(execution)
            )
        org.mockito.kotlin.whenever(
            runRepository.findAllByTargetDayInAndScopeKey(
                java.util.List.of<LocalDate>(
                    targetDay
                ), "scope"
            )
        )
            .thenReturn(java.util.List.of<DailyMarketDataRun>(run))

        service.recordTargets(101L, java.util.List.of<LocalDate>(targetDay), targetDay, startedAt)

        val targetCaptor =
            org.mockito.kotlin.argumentCaptor<DailyMarketDataBatchExecutionTarget>()
        Mockito.verify<DailyMarketDataBatchExecutionTargetRepository>(targetRepository)
            .save<DailyMarketDataBatchExecutionTarget>(targetCaptor.capture())
        Assertions.assertThat<DailyMarketDataRun?>(targetCaptor.lastValue.dailyRun).isSameAs(run)
        Assertions.assertThat(targetCaptor.lastValue.selectionReason!!.name).isEqualTo("REQUESTED")
        Assertions.assertThat(execution.plannedTargetCount).isEqualTo(1)
        org.mockito.kotlin.whenever(
            targetRepository.findAllByBatchExecutionIdOrderByTargetDayAsc(
                10L
            )
        )
            .thenReturn(java.util.List.of<DailyMarketDataBatchExecutionTarget>(targetCaptor.lastValue))
        val reusedTargets = service.recordTargets(
            101L,
            java.util.List.of<LocalDate>(targetDay.minusDays(1)),
            targetDay.minusDays(1),
            startedAt.plusSeconds(5)
        )
        Assertions.assertThat<LocalDate?>(reusedTargets).containsExactly(targetDay)
        Mockito.verify<DailyMarketDataBatchExecutionTargetRepository>(targetRepository, Mockito.times(1))
            .save<DailyMarketDataBatchExecutionTarget>(targetCaptor.lastValue)
        org.mockito.kotlin.whenever(
            targetRepository.findByExecutionAndTargetDayForUpdate(
                10L,
                targetDay
            )
        )
            .thenReturn(Optional.of<DailyMarketDataBatchExecutionTarget>(targetCaptor.lastValue))
        org.mockito.kotlin.whenever(runRepository.findById(20L))
            .thenReturn(Optional.of<DailyMarketDataRun>(run))

        service.startTarget(101L, targetDay, startedAt.plusSeconds(10))
        service.completeTarget(
            101L,
            targetDay,
            20L,
            DailyMarketDataRunStatus.COMPLETED,
            startedAt.plusSeconds(610)
        )

        Assertions.assertThat<DailyMarketDataBatchExecutionTargetStatus?>(targetCaptor.lastValue.status)
            .isEqualTo(DailyMarketDataBatchExecutionTargetStatus.COMPLETED)
        Assertions.assertThat(targetCaptor.lastValue.durationMs).isEqualTo(600000L)
        Assertions.assertThat(execution.completedTargetCount).isEqualTo(1)
        service.complete(101L, DailyMarketDataBatchExecutionStatus.COMPLETED, completedAt)

        Assertions.assertThat<DailyMarketDataBatchExecutionStatus?>(execution.status).isEqualTo(
            DailyMarketDataBatchExecutionStatus.COMPLETED
        )
        Assertions.assertThat(execution.durationMs).isEqualTo(705000L)
    }
}
