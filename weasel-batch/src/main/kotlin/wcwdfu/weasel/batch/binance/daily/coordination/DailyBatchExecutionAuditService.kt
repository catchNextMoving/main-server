package wcwdfu.weasel.batch.binance.daily.coordination

import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTargetStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchTriggerType
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataTargetSelectionReason

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.market.collection.domain.*
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataBatchExecutionTargetRepository
import wcwdfu.weasel.market.collection.infra.DailyMarketDataRunRepository
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.function.Function
import java.util.function.Supplier
import java.util.stream.Collectors

@Service
class DailyBatchExecutionAuditService(
    private val executionRepository: DailyMarketDataBatchExecutionRepository,
    private val targetRepository: DailyMarketDataBatchExecutionTargetRepository,
    private val runRepository: DailyMarketDataRunRepository
) {

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun start(springBatchExecutionId: Long?, scopeKey: String?, startedAt: Instant?) {
        start(springBatchExecutionId, scopeKey, DailyMarketDataBatchTriggerType.AUTOMATIC, null, startedAt)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun start(
        springBatchExecutionId: Long?,
        scopeKey: String?,
        triggerType: DailyMarketDataBatchTriggerType?,
        manualRequest: DailyMarketDataManualRequest?,
        startedAt: Instant?
    ) {
        if (executionRepository.findBySpringBatchExecutionId(springBatchExecutionId).isPresent()) return
        for (active
        in executionRepository.findAllActiveForUpdate(DailyMarketDataBatchExecutionStatus.activeStatuses())) {
            for (target
            in targetRepository.findAllProcessingByBatchExecutionIdForUpdate(active.id)) {
                target.failInterrupted(startedAt!!)
            }
            active.markOrphaned(startedAt!!)
        }
        val execution = DailyMarketDataBatchExecution(
            springBatchExecutionId!!,
            scopeKey!!,
            triggerType!!,
            manualRequest,
            startedAt!!
        )
        execution.refreshCurrentVisibility(startedAt, CURRENT_EXECUTION_VISIBILITY_TTL!!)
        executionRepository.save<DailyMarketDataBatchExecution>(execution)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun recordTargets(
        springBatchExecutionId: Long?,
        targetDays: MutableList<LocalDate>,
        requestedTargetDay: LocalDate?,
        plannedAt: Instant?
    ): MutableList<LocalDate>? {
        val execution = requireExecution(springBatchExecutionId)
        if (execution.targetsPlannedAt != null) {
            return targetRepository.findAllByBatchExecutionIdOrderByTargetDayAsc(execution.id)
                .stream()
                .map<LocalDate> { obj: DailyMarketDataBatchExecutionTarget -> obj.getTargetDay() }
                .toList()
        }
        execution.planTargets(targetDays.size, plannedAt!!)
        if (targetDays.isEmpty()) return mutableListOf<LocalDate>()
        val runsByTargetDay = runsByTargetDay(
            targetDays,
            execution.scopeKey
        )
        for (targetDay in targetDays) {
            targetRepository.save<DailyMarketDataBatchExecutionTarget>(
                DailyMarketDataBatchExecutionTarget(
                    execution,
                    targetDay,
                    runsByTargetDay.get(targetDay),
                    if (targetDay == requestedTargetDay)
                        DailyMarketDataTargetSelectionReason.REQUESTED
                    else
                        DailyMarketDataTargetSelectionReason.BACKLOG
                )
            )
        }
        return java.util.List.copyOf<LocalDate>(targetDays)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun startTarget(springBatchExecutionId: Long?, targetDay: LocalDate?, startedAt: Instant?) {
        val execution = requireExecution(springBatchExecutionId)
        val target = requireTarget(execution.id, targetDay)
        execution.startTarget(targetDay)
        execution.refreshCurrentVisibility(startedAt!!, CURRENT_EXECUTION_VISIBILITY_TTL!!)
        target.start(startedAt)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun completeTarget(
        springBatchExecutionId: Long?,
        targetDay: LocalDate?,
        runId: Long?,
        status: DailyMarketDataRunStatus,
        completedAt: Instant?
    ) {
        val execution = requireExecution(springBatchExecutionId)
        val target = requireTarget(execution.id, targetDay)
        var run = if (runId == null) null else runRepository.findById(runId).orElse(null)
        if (run == null) run = runRepository.findByTargetDayAndScopeKey(targetDay, execution.scopeKey).orElse(null)
        target.complete(run, DailyMarketDataBatchExecutionTargetStatus.from(status), completedAt!!)
        execution.completeTarget()
        execution.refreshCurrentVisibility(completedAt, CURRENT_EXECUTION_VISIBILITY_TTL!!)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun complete(
        springBatchExecutionId: Long?,
        status: DailyMarketDataBatchExecutionStatus?,
        completedAt: Instant?
    ) {
        val execution = requireExecution(springBatchExecutionId)
        execution.complete(status!!, completedAt!!)
        val targets = targetRepository
            .findAllByBatchExecutionIdOrderByTargetDayAsc(execution.id)
        val runsByTargetDay = runsByTargetDay(
            targets.stream().map<LocalDate> { obj: DailyMarketDataBatchExecutionTarget -> obj.getTargetDay() }
                .toList(),
            execution.scopeKey
        )
        for (target in targets) {
            if (target.dailyRun != null) continue
            val run = runsByTargetDay.get(target.getTargetDay())
            if (run != null) target.linkDailyRun(run)
        }
    }

    private fun requireExecution(springBatchExecutionId: Long?): DailyMarketDataBatchExecution {
        return executionRepository.findBySpringBatchExecutionId(springBatchExecutionId)
            .orElseThrow<IllegalStateException>(Supplier {
                IllegalStateException(
                    "Daily batch execution audit not found. springBatchExecutionId=" + springBatchExecutionId
                )
            })
    }

    private fun requireTarget(executionId: Long?, targetDay: LocalDate?): DailyMarketDataBatchExecutionTarget {
        return targetRepository.findByExecutionAndTargetDayForUpdate(executionId, targetDay)
            .orElseThrow<IllegalStateException>(Supplier {
                IllegalStateException(
                    "Daily batch execution target not found. executionId=" + executionId + ", targetDay=" + targetDay
                )
            })
    }

    private fun runsByTargetDay(
        targetDays: MutableList<LocalDate>,
        scopeKey: String?
    ): MutableMap<LocalDate, DailyMarketDataRun> {
        if (targetDays.isEmpty()) return java.util.Map.of<LocalDate, DailyMarketDataRun>()
        return runRepository.findAllByTargetDayInAndScopeKey(targetDays, scopeKey).stream()
            .collect(
                Collectors.toMap(
                    Function { obj: DailyMarketDataRun -> obj.targetDay },
                    Function.identity<DailyMarketDataRun?>()
                )
            )
    }

    companion object { private val CURRENT_EXECUTION_VISIBILITY_TTL: Duration? = Duration.ofHours(2) }
}
