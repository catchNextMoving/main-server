package wcwdfu.weasel.admin.batch.api.response

import java.time.Instant
import java.time.LocalDate

class AdminBatchResponses private constructor() {
    @kotlin.jvm.JvmRecord
    data class Pagination(
        val page: Int,
        val size: Int,
        val totalElements: Long,
        val totalPages: Int
    )

    @kotlin.jvm.JvmRecord
    data class DailyRunPage(
        val items: MutableList<DailyRunSummary>?,
        val pagination: Pagination?
    )

    @kotlin.jvm.JvmRecord
    data class BatchExecutionPage(
        val items: MutableList<BatchExecutionSummary>?,
        val pagination: Pagination?
    )

    @kotlin.jvm.JvmRecord
    data class CurrentBatchExecution(
        val execution: BatchExecutionSummary?
    )

    @kotlin.jvm.JvmRecord
    data class JobExecutionPage(
        val items: MutableList<JobExecutionSummary>?,
        val pagination: Pagination?
    )

    @kotlin.jvm.JvmRecord
    data class CurrentJobExecutions(
        val items: MutableList<JobExecutionSummary>?
    )

    @kotlin.jvm.JvmRecord
    data class JobExecutionSummary(
        val executionId: Long?,
        val jobName: String?,
        val jobType: String?,
        val category: String?,
        val triggerType: String?,
        val status: String?,
        val effectiveStatus: String?,
        val metricsAvailable: Boolean,
        val metricsErrorCode: String?,
        val createdAt: Instant?,
        val startedAt: Instant?,
        val completedAt: Instant?,
        val lastUpdatedAt: Instant?,
        val durationMs: Long?,
        val stepCount: Int,
        val completedStepCount: Int,
        val currentStepName: String?,
        val readCount: Long,
        val writeCount: Long,
        val filterCount: Long,
        val skipCount: Long,
        val metrics: MutableMap<String, Number>?,
        val exitCode: String?,
        val exitMessage: String?,
        val parameters: MutableMap<String, String>?
    )

    @kotlin.jvm.JvmRecord
    data class JobExecutionDetail(
        val execution: JobExecutionSummary?,
        val steps: MutableList<JobStepExecutionSummary>?,
        val dailyExecution: BatchExecutionSummary?,
        val historicalRecovery: HistoricalRecoverySnapshot?
    )

    @kotlin.jvm.JvmRecord
    data class JobStepExecutionSummary(
        val stepExecutionId: Long?,
        val stepName: String?,
        val status: String?,
        val startedAt: Instant?,
        val completedAt: Instant?,
        val lastUpdatedAt: Instant?,
        val durationMs: Long?,
        val commitCount: Long,
        val rollbackCount: Long,
        val readCount: Long,
        val writeCount: Long,
        val filterCount: Long,
        val skipCount: Long,
        val exitCode: String?,
        val exitMessage: String?,
        val metricsAvailable: Boolean,
        val metricsErrorCode: String?,
        val metrics: MutableMap<String, Any?>?
    )

    @kotlin.jvm.JvmRecord
    data class HistoricalRecoverySnapshot(
        val scope: String?,
        val targetMonth: String?,
        val taskCount: Int,
        val statusCounts: MutableMap<String, Long>?,
        val expectedFileCount: Long,
        val availableFileCount: Long,
        val importedFileCount: Long,
        val failedFileCount: Long,
        val sourceCandleRowCount: Long,
        val aggregatedRowCount: Long,
        val generatedFeatureCount: Long,
        val affectedFeatureCount: Long,
        val skippedFeatureCount: Long,
        val lastUpdatedAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class HistoricalRecoveryTaskPage(
        val targetMonth: String?,
        val items: MutableList<HistoricalRecoveryTaskSummary>?,
        val pagination: Pagination?
    )

    @kotlin.jvm.JvmRecord
    data class HistoricalRecoveryTaskSummary(
        val taskId: Long?,
        val targetMonth: String?,
        val marketType: String?,
        val symbol: String?,
        val status: String?,
        val expectedFileCount: Int,
        val availableFileCount: Int,
        val importedFileCount: Int,
        val failedFileCount: Int,
        val sourceCandleRowCount: Long,
        val aggregatedRowCount: Int,
        val generatedFeatureCount: Long,
        val affectedFeatureCount: Long,
        val skippedFeatureCount: Long,
        val pipelineAttemptCount: Int,
        val pipelineLeaseUntil: Instant?,
        val ingestionCompletedAt: Instant?,
        val aggregationCompletedAt: Instant?,
        val featureCompletedAt: Instant?,
        val completedAt: Instant?,
        val failedAt: Instant?,
        val failureStage: String?,
        val errorMessage: String?,
        val createdAt: Instant?,
        val updatedAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class BatchExecutionSummary(
        val batchExecutionId: Long?,
        val triggerType: String?,
        val manualRequestId: Long?,
        val scopeKey: String?,
        val status: String?,
        val currentStage: String?,
        val currentTargetDay: LocalDate?,
        val plannedTargetCount: Int,
        val completedTargetCount: Int,
        val startedAt: Instant?,
        val completedAt: Instant?,
        val durationMs: Long?,
        val targets: MutableList<BatchExecutionTargetSummary>?
    ) {
        constructor(
            batchExecutionId: Long?,
            scopeKey: String?,
            status: String?,
            currentStage: String?,
            currentTargetDay: LocalDate?,
            plannedTargetCount: Int,
            completedTargetCount: Int,
            startedAt: Instant?,
            completedAt: Instant?,
            durationMs: Long?,
            targets: MutableList<BatchExecutionTargetSummary>?
        ) : this(
            batchExecutionId,
            "AUTOMATIC",
            null,
            scopeKey,
            status,
            currentStage,
            currentTargetDay,
            plannedTargetCount,
            completedTargetCount,
            startedAt,
            completedAt,
            durationMs,
            targets
        )
    }

    @kotlin.jvm.JvmRecord
    data class ManualBatchRequestPage(
        val items: MutableList<ManualBatchRequestSummary>?,
        val pagination: Pagination?
    )

    @kotlin.jvm.JvmRecord
    data class ManualBatchRequestSummary(
        val requestId: Long?,
        val periodType: String?,
        val targetDay: LocalDate?,
        val targetMonth: String?,
        val marketTypes: MutableList<String>?,
        val symbolSelectionMode: String?,
        val symbols: MutableList<String>?,
        val sourceIntervals: MutableList<String>?,
        val generatedIntervals: MutableList<String>?,
        val quoteAssets: MutableList<String>?,
        val status: String?,
        val requestedByEmail: String?,
        val reason: String?,
        val errorMessage: String?,
        val launchMode: String?,
        val launchMessage: String?,
        val createdAt: Instant?,
        val launchRequestedAt: Instant?,
        val startedAt: Instant?,
        val completedAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class BatchExecutionTargetSummary(
        val targetDay: LocalDate?,
        val runId: Long?,
        val status: String?,
        val selectionReason: String?,
        val startedAt: Instant?,
        val completedAt: Instant?,
        val durationMs: Long?
    )

    @kotlin.jvm.JvmRecord
    data class DailyRunSummary(
        val id: Long?,
        val targetDay: LocalDate?,
        val scopeKey: String?,
        val status: String?,
        val targetDurationMs: Long?,
        val sourceCheckAttemptCount: Int,
        val sourceDelayWarningAttempts: Int,
        val sourceStaleAttempts: Int,
        val pipelineFailureLimit: Int,
        val expectedFileCount: Int,
        val readyFileCount: Int,
        val missingFileCount: Int,
        val checkErrorFileCount: Int,
        val importedFileCount: Int,
        val failedFileCount: Int,
        val sourceCandleRowCount: Long,
        val aggregatedRowCount: Int,
        val generatedFeatureCount: Long,
        val affectedFeatureCount: Long,
        val skippedFeatureCount: Long,
        val featureRowCount: Long,
        val totalProcessedRowCount: Long,
        val failureStage: String?,
        val errorMessage: String?,
        val firstSourceCheckedAt: Instant?,
        val lastSourceCheckedAt: Instant?,
        val nextSourceCheckAt: Instant?,
        val sourceReadyAt: Instant?,
        val completedAt: Instant?,
        val failedAt: Instant?,
        val createdAt: Instant?,
        val updatedAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class DailyRunDetail(
        val run: DailyRunSummary?,
        val symbolStatusCounts: MutableMap<String, Long>?
    )

    @kotlin.jvm.JvmRecord
    data class DailySymbolRunPage(
        val runId: Long?,
        val items: MutableList<DailySymbolRunSummary>?,
        val pagination: Pagination?
    )

    @kotlin.jvm.JvmRecord
    data class DailySymbolRunSummary(
        val id: Long?,
        val runId: Long?,
        val exchange: String?,
        val marketType: String?,
        val symbol: String?,
        val displayName: String?,
        val status: String?,
        val sourceCheckAttemptCount: Int,
        val expectedFileCount: Int,
        val readyFileCount: Int,
        val missingFileCount: Int,
        val checkErrorFileCount: Int,
        val pipelineAttemptCount: Int,
        val consecutivePipelineFailureCount: Int,
        val pipelineFailureLimit: Int,
        val importedFileCount: Int,
        val failedFileCount: Int,
        val sourceCandleRowCount: Long,
        val aggregatedRowCount: Int,
        val generatedFeatureCount: Long,
        val affectedFeatureCount: Long,
        val skippedFeatureCount: Long,
        val featureRowCount: Long,
        val totalProcessedRowCount: Long,
        val failureStage: String?,
        val errorMessage: String?,
        val lastSourceCheckedAt: Instant?,
        val nextSourceCheckAt: Instant?,
        val sourceReadyAt: Instant?,
        val pipelineLeaseUntil: Instant?,
        val completedAt: Instant?,
        val failedAt: Instant?,
        val retryExhaustedAt: Instant?,
        val updatedAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class DailySymbolRunDetail(
        val symbolRun: DailySymbolRunSummary?,
        val timeline: StageTimeline?,
        val expectedFiles: MutableList<ExpectedFile>?
    )

    @kotlin.jvm.JvmRecord
    data class StageTimeline(
        val ingestionStartedAt: Instant?,
        val ingestionCompletedAt: Instant?,
        val aggregationStartedAt: Instant?,
        val aggregationCompletedAt: Instant?,
        val featureStartedAt: Instant?,
        val featureCompletedAt: Instant?,
        val featurePreparationDurationMs: Long?,
        val featureQueueDurationMs: Long?,
        val featureWriteDurationMs: Long?
    ) {
        constructor(
            ingestionStartedAt: Instant?, ingestionCompletedAt: Instant?,
            aggregationStartedAt: Instant?, aggregationCompletedAt: Instant?,
            featureStartedAt: Instant?, featureCompletedAt: Instant?
        ) : this(
            ingestionStartedAt, ingestionCompletedAt, aggregationStartedAt, aggregationCompletedAt,
            featureStartedAt, featureCompletedAt, null, null, null
        )
    }

    @kotlin.jvm.JvmRecord
    data class ExpectedFile(
        val id: Long?,
        val interval: String?,
        val status: String?,
        val checkedAt: Instant?,
        val checkErrorMessage: String?,
        val sourceUrl: String?,
        val checksumUrl: String?,
        val dataFile: DataFile?
    )

    @kotlin.jvm.JvmRecord
    data class DataFile(
        val id: Long?,
        val status: String?,
        val attemptCount: Int,
        val rowCount: Int?,
        val importedRowCount: Int?,
        val deduplicatedRowCount: Int,
        val ingestionWarningMessage: String?,
        val errorMessage: String?,
        val fileSizeBytes: Long?,
        val discoveredAt: Instant?,
        val downloadedAt: Instant?,
        val claimedAt: Instant?,
        val leaseUntil: Instant?,
        val nextAttemptAt: Instant?,
        val importedAt: Instant?,
        val updatedAt: Instant?
    )

    @kotlin.jvm.JvmRecord
    data class SymbolLifecycleSummary(
        val asOf: Instant?,
        val observationZone: String?,
        val activeSymbolCount: Long,
        val notTradingSymbolCount: Long,
        val unsupportedCandidateCount: Long,
        val unsupportedCompletedCount: Long
    )

    @kotlin.jvm.JvmRecord
    data class SymbolLifecyclePage(
        val asOf: Instant?,
        val observationZone: String?,
        val category: String?,
        val items: MutableList<SymbolLifecycleItem>?,
        val pagination: Pagination?
    )

    @kotlin.jvm.JvmRecord
    data class SymbolLifecycleEventSummary(
        val targetDay: LocalDate?,
        val newSymbolCount: Long,
        val unsupportedCompletedCount: Long
    )

    @kotlin.jvm.JvmRecord
    data class SymbolLifecycleEventPage(
        val targetDay: LocalDate?,
        val eventType: String?,
        val items: MutableList<SymbolLifecycleEventItem>?,
        val pagination: Pagination?
    )

    @kotlin.jvm.JvmRecord
    data class SymbolLifecycleEventItem(
        val eventId: Long?,
        val eventType: String?,
        val targetDay: LocalDate?,
        val runId: Long?,
        val symbolId: Long?,
        val exchange: String?,
        val marketType: String?,
        val symbol: String?,
        val displayName: String?,
        val occurredAt: Instant?,
        val reasonCode: String?
    )

    @kotlin.jvm.JvmRecord
    data class SymbolLifecycleItem(
        val symbolId: Long?,
        val lifecycleCategory: String?,
        val exchange: String?,
        val marketType: String?,
        val symbol: String?,
        val displayName: String?,
        val status: String?,
        val providerStatus: String?,
        val missingObservationCount: Int,
        val lastMissingObservationDate: LocalDate?,
        val firstSeenAt: Instant?,
        val lastSeenAt: Instant?,
        val statusObservedAt: Instant?,
        val reasonCode: String?
    )

    @kotlin.jvm.JvmRecord
    data class Error(
        val code: String?,
        val message: String?,
        val details: MutableMap<String, Any?>?
    )
}
