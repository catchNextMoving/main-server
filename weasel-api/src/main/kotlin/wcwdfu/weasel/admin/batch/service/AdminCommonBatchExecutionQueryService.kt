package wcwdfu.weasel.admin.batch.service

import wcwdfu.weasel.common.text.isJavaBlank

import kotlin.streams.asStream
import kotlin.math.ceil
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.CurrentJobExecutions
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionDetail
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobExecutionSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.JobStepExecutionSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.Pagination

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.*
import wcwdfu.weasel.admin.batch.service.BatchExecutionContextMetricReader.MetricReadResult
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.ExecutionRow
import wcwdfu.weasel.admin.batch.service.SpringBatchExecutionQueryRepository.StepRow
import wcwdfu.weasel.market.collection.observability.BinanceBatchObservationContract
import java.time.*
import java.util.function.Function
import java.util.function.Supplier

@Service
class AdminCommonBatchExecutionQueryService(
    private val repository: SpringBatchExecutionQueryRepository,
    private val dailyExecutionQueryService: AdminBatchExecutionQueryService,
    private val historicalRecoveryQueryService: AdminHistoricalRecoveryQueryService,
    private val metricReader: BatchExecutionContextMetricReader
) {
    @Transactional(readOnly = true)
    fun executions(
        executedOn: LocalDate?,
        jobName: String?,
        status: String?,
        page: Int,
        size: Int
    ): JobExecutionPage {
        val pageable = AdminBatchQuerySupport.pageRequest(page, size)
        val normalizedJobName = AdminBatchQuerySupport.normalized(jobName)
        val normalizedStatus = normalizeStatus(status)
        val startedAt = if (executedOn == null) null else utcStartOfDay(executedOn)
        val endedAt = if (executedOn == null) null else utcStartOfDay(executedOn.plusDays(1))
        val slice = repository.findExecutions(
            startedAt,
            endedAt,
            normalizedJobName,
            normalizedStatus,
            if (pageable.getOffset() > Int.MAX_VALUE) Int.MAX_VALUE else pageable.getOffset().toInt(),
            size
        )
        val items = summaries(slice.items!!)
        val totalPages = if (slice.totalElements == 0L) 0 else ceil(slice.totalElements.toDouble() / size).toInt()
        return JobExecutionPage(items, Pagination(page, size, slice.totalElements, totalPages))
    }

    @Transactional(readOnly = true)
    fun currentExecutions(): CurrentJobExecutions {
        return CurrentJobExecutions(summaries(repository.findActiveExecutions()))
    }

    @Transactional(readOnly = true)
    fun execution(executionId: Long): JobExecutionDetail {
        val execution = repository.findExecution(executionId).orElseThrow<AdminBatchApiException>(Supplier {
            AdminBatchApiException(
                HttpStatus.NOT_FOUND,
                "ADMIN_BATCH_EXECUTION_NOT_FOUND",
                "배치 실행을 찾을 수 없습니다.",
                java.util.Map.of<String, Any?>("executionId", executionId)
            )
        }
        )
        val parametersByExecution = repository.findParameters(java.util.List.of<Long>(executionId))
        val stepRows =
            repository.findSteps(java.util.List.of<Long>(executionId)).getOrDefault(executionId, mutableListOf<StepRow>())
        val steps = observedSteps(stepRows)
        val parameters = publicParameters(parametersByExecution.getOrDefault(executionId, java.util.Map.of<String, String>()))
        val summary = summary(execution, parameters, steps)
        val dailyExecution = if (BinanceBatchObservationContract.isDailyPipeline(execution.jobName))
            dailyExecutionQueryService.findBySpringBatchExecutionId(executionId)
        else
            null
        return JobExecutionDetail(
            summary,
            steps.stream()
                .map<JobStepExecutionSummary> { observedStep: ObservedStep -> this.stepSummary(observedStep) }
                .toList(),
            dailyExecution,
            historicalRecoveryQueryService.snapshot(execution.jobName, parameters)
        )
    }

    private fun summaries(executions: MutableList<ExecutionRow>): MutableList<JobExecutionSummary> {
        val executionIds = executions.stream().map<Long>(ExecutionRow::executionId).toList()
        val parameters = repository.findParameters(executionIds)
        val steps = repository.findSteps(executionIds)
        return executions.stream()
            .map<JobExecutionSummary> { execution: ExecutionRow ->
                summary(
                    execution,
                    publicParameters(parameters.getOrDefault(execution.executionId, java.util.Map.of<String, String>())),
                    observedSteps(steps.getOrDefault(execution.executionId, mutableListOf<StepRow>()))
                )
            }
            .toList()
    }

    private fun summary(
        execution: ExecutionRow,
        parameters: MutableMap<String, String>,
        steps: MutableList<ObservedStep>
    ): JobExecutionSummary {
        val descriptor = BinanceBatchObservationContract.descriptor(execution.jobName)
        val effectiveStatus = effectiveStatus(execution.status, steps)
        val metricsAvailable = steps.stream().allMatch { step: ObservedStep -> step.metrics.available }
        val metricsErrorCode = steps.firstNotNullOfOrNull { it.metrics.errorCode }
        return JobExecutionSummary(
            execution.executionId,
            execution.jobName,
            descriptor!!.jobType,
            descriptor.category,
            parameters.getOrDefault(
                BinanceBatchObservationContract.TRIGGER_TYPE_PARAMETER,
                BinanceBatchObservationContract.inferredTriggerType(execution.jobName)
            ),
            execution.status,
            effectiveStatus,
            metricsAvailable,
            metricsErrorCode,
            instant(execution.createdAt),
            instant(execution.startedAt),
            instant(execution.completedAt),
            instant(execution.lastUpdatedAt),
            duration(execution.startedAt, execution.completedAt),
            steps.size,
            steps.stream().filter { step: ObservedStep -> "COMPLETED" == step.row.status }.count().toInt(),
            currentStepName(steps),
            steps.stream().mapToLong { step: ObservedStep -> step.row.readCount }.sum(),
            steps.stream().mapToLong { step: ObservedStep -> step.row.writeCount }.sum(),
            steps.stream().mapToLong { step: ObservedStep -> step.row.filterCount }.sum(),
            steps.stream().mapToLong { step: ObservedStep -> step.row.skipCount() }.sum(),
            aggregateMetrics(steps),
            execution.exitCode,
            conciseExitMessage(execution.exitCode, execution.exitMessage, effectiveStatus),
            parameters
        )
    }

    private fun stepSummary(observedStep: ObservedStep): JobStepExecutionSummary {
        val step = observedStep.row
        val metrics = observedStep.metrics
        return JobStepExecutionSummary(
            step.stepExecutionId,
            step.stepName,
            step.status,
            instant(step.startedAt),
            instant(step.completedAt),
            instant(step.lastUpdatedAt),
            duration(step.startedAt, step.completedAt),
            step.commitCount,
            step.rollbackCount,
            step.readCount,
            step.writeCount,
            step.filterCount,
            step.skipCount(),
            step.exitCode,
            conciseExitMessage(
                step.exitCode,
                step.exitMessage,
                effectiveStatus(step.status, java.util.List.of<ObservedStep>(observedStep))
            ),
            metrics.available,
            metrics.errorCode,
            metrics.metrics
        )
    }

    private fun observedSteps(steps: MutableList<StepRow>): MutableList<ObservedStep> {
        return steps.stream()
            .map<ObservedStep> { step: StepRow ->
                ObservedStep(
                    step,
                    metricReader.read(step.stepExecutionId, step.serializedContext)
                )
            }
            .toList()
    }

    private fun publicParameters(parameters: Map<String, String?>): MutableMap<String, String> {
        val result: MutableMap<String, String> = LinkedHashMap<String, String>()
        parameters.forEach { (key: String?, value: String?) ->
            if (BinanceBatchObservationContract.publicParameters()!!.contains(key!!) && value != null) {
                result.put(key, value)
            }
        }
        return java.util.Map.copyOf<String, String>(result)
    }

    private fun normalizeStatus(status: String?): String? {
        var normalized = AdminBatchQuerySupport.normalized(status)
        if (normalized == null) return null
        normalized = normalized.uppercase()
        if (!VALID_STATUSES.contains(normalized)) throw AdminBatchQuerySupport.invalidRequest("지원하지 않는 배치 실행 상태입니다.")
        return normalized
    }

    private fun effectiveStatus(status: String?, steps: MutableList<ObservedStep>): String? {
        if ("COMPLETED" != status) return status
        val warning = steps.stream()
            .map<MutableMap<String, Any?>?> { step: ObservedStep -> step.metrics.metrics }
            .anyMatch { metrics: MutableMap<String, Any?>? ->
                BinanceBatchObservationContract.warningMetrics().stream()
                    .anyMatch { key: String -> positive(metrics!!, key) }
            }
        return if (warning) "COMPLETED_WITH_WARNINGS" else status
    }

    private fun positive(metrics: MutableMap<String, Any?>, key: String?): Boolean {
        val value = metrics.get(key)
        return value is Number && value.toLong() > 0
    }

    private fun aggregateMetrics(steps: MutableList<ObservedStep>): MutableMap<String, Number> {
        val totals: MutableMap<String, Number> = LinkedHashMap<String, Number>()
        steps.stream()
            .flatMap<MutableMap.MutableEntry<String, Any?>?> { step: ObservedStep -> step.metrics.metrics!!.entries.stream() }
            .filter { entry: MutableMap.MutableEntry<String, Any?>? -> entry!!.value is Number }
            .forEach { entry: MutableMap.MutableEntry<String, Any?>? ->
                totals.merge(
                    entry!!.key,
                    (entry.value as Number).toLong()
                ) { left: Number?, right: Number -> left!!.toLong() + right.toLong() }
            }
        return java.util.Map.copyOf<String, Number>(totals)
    }

    private fun currentStepName(steps: MutableList<ObservedStep>): String? {
        return steps.stream()
            .map<StepRow>(ObservedStep::row)
            .filter { step: StepRow -> "STARTING" == step.status || "STARTED" == step.status }
            .reduce { first: StepRow?, second: StepRow -> second }
            .map<String>(StepRow::stepName)
            .orElse(null)
    }

    private fun conciseExitMessage(exitCode: String?, exitMessage: String?, effectiveStatus: String?): String? {
        val value = AdminBatchQuerySupport.normalized(exitMessage)
        if (value == null) {
            if ("COMPLETED_WITH_WARNINGS" == effectiveStatus) return "실행은 종료되었으나 실패하거나 미완료된 작업이 있습니다."
            return if ("COMPLETED" == exitCode) "성공하였습니다." else null
        }
        var summary: String = value.lineSequence().asStream()
            .map<String> { obj: String -> obj.trim { it <= ' ' } }
            .filter { line: String -> line.startsWith("Caused by:") }
            .reduce { first: String?, second: String -> second }
            .map<String>(Function { line: String -> line.substring("Caused by:".length).trim { it <= ' ' } })
            .orElseGet(Supplier { firstMessageLine(value) })
        summary = simplifyExceptionClass(summary.replace("\\s+".toRegex(), " ").trim { it <= ' ' })
        if (summary.length <= EXIT_MESSAGE_MAX_LENGTH) return summary
        return summary.substring(0, EXIT_MESSAGE_MAX_LENGTH - 3) + "..."
    }

    private fun firstMessageLine(exitMessage: String): String {
        return exitMessage.lineSequence().asStream()
            .map<String> { obj: String -> obj.trim { it <= ' ' } }
            .filter { line: String -> !line.isJavaBlank() && !line.startsWith("at ") && !line.startsWith("... ") }
            .findFirst()
            .orElse(exitMessage)
    }

    private fun simplifyExceptionClass(message: String): String {
        val separator: Int = message.indexOf(':')
        val type = if (separator < 0) message else message.substring(0, separator)
        val packageSeparator: Int = type.lastIndexOf('.')
        if (packageSeparator < 0 || (!type.endsWith("Exception") && !type.endsWith("Error"))) return message
        return type.substring(packageSeparator + 1) + (if (separator < 0) "" else message.substring(separator))
    }

    private fun utcStartOfDay(executedOn: LocalDate): LocalDateTime? {
        return executedOn.atStartOfDay(EXECUTION_ZONE).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime()
    }

    private fun instant(value: LocalDateTime?): Instant? {
        return if (value == null) null else value.toInstant(ZoneOffset.UTC)
    }

    private fun duration(startedAt: LocalDateTime?, completedAt: LocalDateTime?): Long? {
        return if (startedAt == null || completedAt == null)
            null
        else
            Duration.between(startedAt, completedAt).toMillis()
    }

    @kotlin.jvm.JvmRecord
    private data class ObservedStep(val row: StepRow, val metrics: MetricReadResult)
    companion object {
        private val EXECUTION_ZONE: ZoneId = ZoneId.of("Asia/Seoul")
        private const val EXIT_MESSAGE_MAX_LENGTH = 300
        private val VALID_STATUSES: MutableSet<String> = mutableSetOf<String>(
            "COMPLETED", "STARTING", "STARTED", "STOPPING", "STOPPED", "FAILED", "ABANDONED", "UNKNOWN"
        )
    }
}
