package wcwdfu.weasel.batch.binance.recovery.execution

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryRequest
import wcwdfu.weasel.batch.binance.recovery.HistoricalMonthRecoveryResult
import wcwdfu.weasel.batch.binance.recovery.manifest.HistoricalMonthRecoveryManifest
import wcwdfu.weasel.batch.search.feature.ChartWindowFeatureGenerationResult
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryStatus
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryTask
import wcwdfu.weasel.market.recovery.infra.HistoricalMonthRecoveryTaskRepository
import java.time.Clock
import java.time.Instant
import java.util.function.Supplier

@Service
class HistoricalMonthRecoveryStateService(
    private val taskRepository: HistoricalMonthRecoveryTaskRepository,
    private val clock: Clock
) {

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun claim(
        taskId: Long?,
        executionToken: String?,
        request: HistoricalMonthRecoveryRequest
    ): HistoricalMonthRecoveryTarget? {
        val task = taskRepository.findByIdForUpdate(taskId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Historical recovery task not found: " + taskId) })
        val now = Instant.now(clock)
        if (!task.claim(executionToken!!, now, now.plus(request.pipelineLeaseDuration))) return null
        taskRepository.saveAndFlush<HistoricalMonthRecoveryTask>(task)
        return HistoricalMonthRecoveryTarget(
            task.id,
            task.marketSymbol!!.id,
            task.marketSymbol!!.getMarketType(),
            task.marketSymbol!!.symbol!!,
            task.getTargetMonth(),
            task.getStatus()
        )
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun completeIngestion(
        taskId: Long?,
        executionToken: String?,
        summary: HistoricalMonthRecoveryFileSummary,
        request: HistoricalMonthRecoveryRequest
    ) {
        val task = locked(taskId)
        val now = Instant.now(clock)
        task.completeIngestion(
            executionToken,
            summary.importedFileCount,
            summary.failedFileCount,
            summary.sourceCandleRowCount,
            now,
            now.plus(request.pipelineLeaseDuration)
        )
        taskRepository.saveAndFlush<HistoricalMonthRecoveryTask>(task)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun completeAggregation(
        taskId: Long?,
        executionToken: String?,
        aggregatedRowCount: Int,
        request: HistoricalMonthRecoveryRequest
    ) {
        val task = locked(taskId)
        val now = Instant.now(clock)
        task.completeAggregation(
            executionToken,
            aggregatedRowCount,
            now,
            now.plus(request.pipelineLeaseDuration)
        )
        taskRepository.saveAndFlush<HistoricalMonthRecoveryTask>(task)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun completeFeatures(
        taskId: Long?,
        executionToken: String?,
        result: ChartWindowFeatureGenerationResult
    ) {
        val task = locked(taskId)
        task.completeFeatures(
            executionToken,
            result.generatedWindowCount,
            result.affectedRowCount,
            result.skippedWindowCount,
            Instant.now(clock)
        )
        taskRepository.saveAndFlush<HistoricalMonthRecoveryTask>(task)
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun fail(taskId: Long?, executionToken: String?, failure: RuntimeException) {
        val task = locked(taskId)
        val message: String? = if (failure.message == null || failure.message!!.isJavaBlank())
            failure.javaClass.getSimpleName()
        else
            failure.javaClass.getSimpleName() + ": " + failure.message
        task.fail(executionToken, message, Instant.now(clock))
        taskRepository.saveAndFlush<HistoricalMonthRecoveryTask>(task)
    }

    fun result(
        request: HistoricalMonthRecoveryRequest,
        manifest: HistoricalMonthRecoveryManifest
    ): HistoricalMonthRecoveryResult {
        val tasks: MutableList<HistoricalMonthRecoveryTask> = taskRepository.findAllById(manifest.taskIds!!)
        return HistoricalMonthRecoveryResult(
            request.targetMonth,
            manifest.catalogSymbolCount,
            manifest.monthSourceSymbolCount,
            tasks.size,
            count(tasks, HistoricalMonthRecoveryStatus.COMPLETED),
            count(tasks, HistoricalMonthRecoveryStatus.FAILED),
            count(tasks, HistoricalMonthRecoveryStatus.SOURCE_INCOMPLETE),
            tasks.stream().mapToInt { obj: HistoricalMonthRecoveryTask -> obj.importedFileCount }.sum(),
            tasks.stream().mapToLong { obj: HistoricalMonthRecoveryTask -> obj.sourceCandleRowCount }.sum(),
            tasks.stream().mapToInt { obj: HistoricalMonthRecoveryTask -> obj.aggregatedRowCount }.sum(),
            tasks.stream().mapToLong { obj: HistoricalMonthRecoveryTask -> obj.generatedFeatureCount }.sum(),
            tasks.stream().mapToLong { obj: HistoricalMonthRecoveryTask -> obj.affectedFeatureCount }.sum(),
            tasks.stream().mapToLong { obj: HistoricalMonthRecoveryTask -> obj.skippedFeatureCount }.sum()
        )
    }

    private fun locked(taskId: Long?): HistoricalMonthRecoveryTask {
        return taskRepository.findByIdForUpdate(taskId)
            .orElseThrow<IllegalArgumentException>(Supplier { IllegalArgumentException("Historical recovery task not found: " + taskId) })
    }

    private fun count(tasks: MutableList<HistoricalMonthRecoveryTask>, status: HistoricalMonthRecoveryStatus?): Int {
        return tasks.stream().filter { task: HistoricalMonthRecoveryTask -> task.getStatus() == status }.count()
            .toInt()
    }
}
