package wcwdfu.weasel.admin.batch.service

import kotlin.math.ceil
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoverySnapshot
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoveryTaskPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.HistoricalRecoveryTaskSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.Pagination

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.*
import wcwdfu.weasel.admin.batch.service.HistoricalRecoveryAdminQueryRepository.HistoricalRecoveryTaskRow
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract
import java.time.Instant
import java.time.OffsetDateTime
import java.time.YearMonth
import java.util.function.Function
import java.util.function.Supplier

@Service
class AdminHistoricalRecoveryQueryService(private val repository: HistoricalRecoveryAdminQueryRepository) {
    @Transactional(readOnly = true)
    fun tasks(
        targetMonth: String,
        status: String?,
        marketType: String?,
        query: String?,
        page: Int,
        size: Int
    ): HistoricalRecoveryTaskPage {
        val pageable = AdminBatchQuerySupport.pageRequest(page, size)
        val month = parseTargetMonth(targetMonth)
        val normalizedStatus = normalizeOptional(status, VALID_STATUSES, "복구 task 상태")
        val normalizedMarketType = normalizeOptional(marketType, VALID_MARKET_TYPES, "시장 유형")
        var normalizedQuery = AdminBatchQuerySupport.normalized(query)
        if (normalizedQuery != null) normalizedQuery = normalizedQuery.uppercase()
        val slice = repository.findTasks(
            month.atDay(1),
            normalizedStatus,
            normalizedMarketType,
            normalizedQuery,
            if (pageable.getOffset() > Int.MAX_VALUE) Int.MAX_VALUE else pageable.getOffset().toInt(),
            size
        )
        val totalPages = if (slice.totalElements == 0L) 0 else ceil(slice.totalElements.toDouble() / size).toInt()
        return HistoricalRecoveryTaskPage(
            month.toString(),
            slice.items!!.stream()
                .map<HistoricalRecoveryTaskSummary> { task: HistoricalRecoveryTaskRow -> this.taskSummary(task) }
                .toList(),
            Pagination(page, size, slice.totalElements, totalPages)
        )
    }

    @Transactional(readOnly = true)
    fun task(taskId: Long): HistoricalRecoveryTaskSummary? {
        return repository.findTask(taskId)
            .map<HistoricalRecoveryTaskSummary>(Function { task: HistoricalRecoveryTaskRow -> this.taskSummary(task) })
            .orElseThrow<AdminBatchApiException>(Supplier {
                AdminBatchApiException(
                    HttpStatus.NOT_FOUND,
                    "ADMIN_HISTORICAL_RECOVERY_TASK_NOT_FOUND",
                    "과거 월별 복구 task를 찾을 수 없습니다.",
                    java.util.Map.of<String, Any?>("taskId", taskId)
                )
            })
    }

    fun snapshot(jobName: String?, parameters: MutableMap<String, String>): HistoricalRecoverySnapshot? {
        if (!BinanceBatchObservationContract.isHistoricalRecovery(jobName)) return null
        val targetMonthValue = parameters.get(BinanceBatchObservationContract.TARGET_MONTH_PARAMETER)
        if (targetMonthValue == null) return null
        val targetMonth = YearMonth.parse(targetMonthValue)
        val targetMonthStart = targetMonth.atDay(1)
        val row = repository.findSnapshot(targetMonthStart).orElse(null)
        if (row == null) return null
        return HistoricalRecoverySnapshot(
            "CURRENT_TARGET_MONTH_STATE",
            targetMonth.toString(),
            row.taskCount,
            repository.findStatusCounts(targetMonthStart),
            row.expectedFileCount,
            row.availableFileCount,
            row.importedFileCount,
            row.failedFileCount,
            row.sourceCandleRowCount,
            row.aggregatedRowCount,
            row.generatedFeatureCount,
            row.affectedFeatureCount,
            row.skippedFeatureCount,
            instant(row.lastUpdatedAt)
        )
    }

    private fun taskSummary(task: HistoricalRecoveryTaskRow): HistoricalRecoveryTaskSummary {
        return HistoricalRecoveryTaskSummary(
            task.taskId,
            YearMonth.from(task.targetMonth).toString(),
            task.marketType,
            task.symbol,
            task.status,
            task.expectedFileCount,
            task.availableFileCount,
            task.importedFileCount,
            task.failedFileCount,
            task.sourceCandleRowCount,
            task.aggregatedRowCount,
            task.generatedFeatureCount,
            task.affectedFeatureCount,
            task.skippedFeatureCount,
            task.pipelineAttemptCount,
            instant(task.pipelineLeaseUntil),
            instant(task.ingestionCompletedAt),
            instant(task.aggregationCompletedAt),
            instant(task.featureCompletedAt),
            instant(task.completedAt),
            instant(task.failedAt),
            task.failureStage,
            task.errorMessage,
            instant(task.createdAt),
            instant(task.updatedAt)
        )
    }

    private fun normalizeOptional(value: String?, allowed: MutableSet<String>, name: String?): String? {
        var normalized = AdminBatchQuerySupport.normalized(value)
        if (normalized == null) return null
        normalized = normalized.uppercase()
        if (!allowed.contains(normalized)) throw AdminBatchQuerySupport.invalidRequest("지원하지 않는 " + name + "입니다.")
        return normalized
    }

    private fun parseTargetMonth(value: String): YearMonth {
        try { return YearMonth.parse(value) } catch (exception: RuntimeException) {
            throw AdminBatchQuerySupport.invalidRequest("targetMonth는 yyyy-MM 형식이어야 합니다.")
        }
    }

    private fun instant(value: OffsetDateTime?): Instant? { return if (value == null) null else value.toInstant() }

    companion object {
        private val VALID_STATUSES: MutableSet<String> = mutableSetOf<String>(
            "PENDING", "SOURCE_INCOMPLETE", "INGESTING", "AGGREGATING", "GENERATING_FEATURES", "COMPLETED", "FAILED"
        )
        private val VALID_MARKET_TYPES: MutableSet<String> =
            mutableSetOf<String>("SPOT", "USD_M_FUTURES", "COIN_M_FUTURES")
    }
}
