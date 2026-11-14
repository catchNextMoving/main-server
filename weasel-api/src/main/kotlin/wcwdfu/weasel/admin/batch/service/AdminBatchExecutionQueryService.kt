package wcwdfu.weasel.admin.batch.service

import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.BatchExecutionTargetSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.CurrentBatchExecution

import org.springframework.data.domain.Page
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.*
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionTargetRepository
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.function.Function

@Service
class AdminBatchExecutionQueryService(
    private val executionRepository: DailyMarketDataBatchExecutionRepository,
    private val targetRepository: DailyMarketDataBatchExecutionTargetRepository,
    private val clock: Clock
) {
    @Transactional(readOnly = true)
    fun executions(executedOn: LocalDate?, page: Int, size: Int): BatchExecutionPage {
        val pageable = AdminBatchQuerySupport.pageRequest(page, size)
        val result: Page<DailyMarketDataBatchExecution>
        if (executedOn == null) result = executionRepository.findAllByOrderByStartedAtDescIdDesc(pageable) else {
            val startedAt = executedOn.atStartOfDay(EXECUTION_ZONE).toInstant()
            val endedAt = executedOn.plusDays(1).atStartOfDay(EXECUTION_ZONE).toInstant()
            result = executionRepository
                .findAllByStartedAtGreaterThanEqualAndStartedAtLessThanOrderByStartedAtDescIdDesc(
                    startedAt,
                    endedAt,
                    pageable
                )
        }
        val targets = targetsByExecutionId(result.getContent())
        return BatchExecutionPage(
            result.getContent().stream()
                .map<BatchExecutionSummary> { execution: DailyMarketDataBatchExecution ->
                    summary(
                        execution, targets.getOrDefault(
                            execution.id,
                            mutableListOf<wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget>()
                        )
                    )
                }
                .toList(),
            AdminBatchQuerySupport.pagination(result, page, size)
        )
    }

    @Transactional(readOnly = true)
    fun currentExecution(): CurrentBatchExecution {
        val execution = executionRepository
            .findFirstByStatusInAndVisibleUntilAfterOrderByStartedAtDescIdDesc(
                DailyMarketDataBatchExecutionStatus.activeStatuses(),
                Instant.now(clock)
            )
            .orElse(null)
        if (execution == null) return CurrentBatchExecution(null)
        return CurrentBatchExecution(
            summary(
                execution,
                targetRepository.findAllByBatchExecutionIdOrderByTargetDayAsc(execution.id)
            )
        )
    }

    @Transactional(readOnly = true)
    fun findBySpringBatchExecutionId(springBatchExecutionId: Long?): BatchExecutionSummary? {
        return executionRepository.findBySpringBatchExecutionId(springBatchExecutionId)
            .map<BatchExecutionSummary>(Function { execution: DailyMarketDataBatchExecution ->
                summary(
                    execution,
                    targetRepository.findAllByBatchExecutionIdOrderByTargetDayAsc(execution.id)
                )
            })
            .orElse(null)
    }

    private fun targetsByExecutionId(
        executions: MutableList<DailyMarketDataBatchExecution>
    ): MutableMap<Long, MutableList<DailyMarketDataBatchExecutionTarget>> {
        val executionIds = executions.map { requireNotNull(it.id) }
        if (executionIds.isEmpty()) return linkedMapOf()
        return targetRepository.findAllByBatchExecutionIdInOrderByTargetDayAsc(executionIds.toMutableList())
            .groupBy { requireNotNull(it.getBatchExecution().id) }
            .mapValuesTo(linkedMapOf()) { it.value.toMutableList() }
    }

    private fun summary(
        execution: DailyMarketDataBatchExecution,
        targets: MutableList<DailyMarketDataBatchExecutionTarget>
    ): BatchExecutionSummary {
        return BatchExecutionSummary(
            execution.springBatchExecutionId,
            execution.triggerType!!.name,
            if (execution.manualRequest == null) null else execution.manualRequest!!.id,
            execution.scopeKey,
            execution.status!!.name,
            if (execution.currentStage == null) null else execution.currentStage!!.name,
            execution.currentTargetDay,
            execution.plannedTargetCount,
            execution.completedTargetCount,
            execution.getStartedAt(),
            execution.completedAt,
            execution.durationMs,
            targets.stream().map<BatchExecutionTargetSummary> { target: DailyMarketDataBatchExecutionTarget ->
                this.targetSummary(target)
            }.toList()
        )
    }

    private fun targetSummary(target: DailyMarketDataBatchExecutionTarget): BatchExecutionTargetSummary {
        return BatchExecutionTargetSummary(
            target.getTargetDay(),
            if (target.dailyRun == null) null else target.dailyRun!!.id,
            target.status!!.name,
            target.selectionReason!!.name,
            target.getStartedAt(),
            target.completedAt,
            target.durationMs
        )
    }

    companion object { private val EXECUTION_ZONE: ZoneId = ZoneId.of("Asia/Seoul") }
}
