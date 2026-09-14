package wcwdfu.weasel.admin.batch.api.response;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

public final class AdminBatchResponses {

    private AdminBatchResponses() {
    }

    public record Pagination(
        int page,
        int size,
        long totalElements,
        int totalPages
    ) {
    }

    public record DailyRunPage(
        List<DailyRunSummary> items,
        Pagination pagination
    ) {
    }

    public record BatchExecutionPage(
        List<BatchExecutionSummary> items,
        Pagination pagination
    ) {
    }

    public record CurrentBatchExecution(
        BatchExecutionSummary execution
    ) {
    }

    public record JobExecutionPage(
        List<JobExecutionSummary> items,
        Pagination pagination
    ) {
    }

    public record CurrentJobExecutions(
        List<JobExecutionSummary> items
    ) {
    }

    public record JobExecutionSummary(
        Long executionId,
        String jobName,
        String jobType,
        String category,
        String triggerType,
        String status,
        String effectiveStatus,
        boolean metricsAvailable,
        String metricsErrorCode,
        Instant createdAt,
        Instant startedAt,
        Instant completedAt,
        Instant lastUpdatedAt,
        Long durationMs,
        int stepCount,
        int completedStepCount,
        String currentStepName,
        long readCount,
        long writeCount,
        long filterCount,
        long skipCount,
        Map<String, Number> metrics,
        String exitCode,
        String exitMessage,
        Map<String, String> parameters
    ) {
    }

    public record JobExecutionDetail(
        JobExecutionSummary execution,
        List<JobStepExecutionSummary> steps,
        BatchExecutionSummary dailyExecution,
        HistoricalRecoverySnapshot historicalRecovery
    ) {
    }

    public record JobStepExecutionSummary(
        Long stepExecutionId,
        String stepName,
        String status,
        Instant startedAt,
        Instant completedAt,
        Instant lastUpdatedAt,
        Long durationMs,
        long commitCount,
        long rollbackCount,
        long readCount,
        long writeCount,
        long filterCount,
        long skipCount,
        String exitCode,
        String exitMessage,
        boolean metricsAvailable,
        String metricsErrorCode,
        Map<String, Object> metrics
    ) {
    }

    public record HistoricalRecoverySnapshot(
        String scope,
        String targetMonth,
        int taskCount,
        Map<String, Long> statusCounts,
        long expectedFileCount,
        long availableFileCount,
        long importedFileCount,
        long failedFileCount,
        long sourceCandleRowCount,
        long aggregatedRowCount,
        long generatedFeatureCount,
        long affectedFeatureCount,
        long skippedFeatureCount,
        Instant lastUpdatedAt
    ) {
    }

    public record HistoricalRecoveryTaskPage(
        String targetMonth,
        List<HistoricalRecoveryTaskSummary> items,
        Pagination pagination
    ) {
    }

    public record HistoricalRecoveryTaskSummary(
        Long taskId,
        String targetMonth,
        String marketType,
        String symbol,
        String status,
        int expectedFileCount,
        int availableFileCount,
        int importedFileCount,
        int failedFileCount,
        long sourceCandleRowCount,
        int aggregatedRowCount,
        long generatedFeatureCount,
        long affectedFeatureCount,
        long skippedFeatureCount,
        int pipelineAttemptCount,
        Instant pipelineLeaseUntil,
        Instant ingestionCompletedAt,
        Instant aggregationCompletedAt,
        Instant featureCompletedAt,
        Instant completedAt,
        Instant failedAt,
        String failureStage,
        String errorMessage,
        Instant createdAt,
        Instant updatedAt
    ) {
    }

    public record BatchExecutionSummary(
        Long batchExecutionId,
        String triggerType,
        Long manualRequestId,
        String scopeKey,
        String status,
        String currentStage,
        LocalDate currentTargetDay,
        int plannedTargetCount,
        int completedTargetCount,
        Instant startedAt,
        Instant completedAt,
        Long durationMs,
        List<BatchExecutionTargetSummary> targets
    ) {
        public BatchExecutionSummary(
            Long batchExecutionId,
            String scopeKey,
            String status,
            String currentStage,
            LocalDate currentTargetDay,
            int plannedTargetCount,
            int completedTargetCount,
            Instant startedAt,
            Instant completedAt,
            Long durationMs,
            List<BatchExecutionTargetSummary> targets
        ) {
            this(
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
            );
        }
    }

    public record ManualBatchRequestPage(
        List<ManualBatchRequestSummary> items,
        Pagination pagination
    ) {
    }

    public record ManualBatchRequestSummary(
        Long requestId,
        String periodType,
        LocalDate targetDay,
        String targetMonth,
        List<String> marketTypes,
        String symbolSelectionMode,
        List<String> symbols,
        List<String> sourceIntervals,
        List<String> generatedIntervals,
        List<String> quoteAssets,
        String status,
        String requestedByEmail,
        String reason,
        String errorMessage,
        String launchMode,
        String launchMessage,
        Instant createdAt,
        Instant launchRequestedAt,
        Instant startedAt,
        Instant completedAt
    ) {
    }

    public record BatchExecutionTargetSummary(
        LocalDate targetDay,
        Long runId,
        String status,
        String selectionReason,
        Instant startedAt,
        Instant completedAt,
        Long durationMs
    ) {
    }

    public record DailyRunSummary(
        Long id,
        LocalDate targetDay,
        String scopeKey,
        String status,
        Long targetDurationMs,
        int sourceCheckAttemptCount,
        int sourceDelayWarningAttempts,
        int sourceStaleAttempts,
        int pipelineFailureLimit,
        int expectedFileCount,
        int readyFileCount,
        int missingFileCount,
        int checkErrorFileCount,
        int importedFileCount,
        int failedFileCount,
        long sourceCandleRowCount,
        int aggregatedRowCount,
        long generatedFeatureCount,
        long affectedFeatureCount,
        long skippedFeatureCount,
        long featureRowCount,
        long totalProcessedRowCount,
        String failureStage,
        String errorMessage,
        Instant firstSourceCheckedAt,
        Instant lastSourceCheckedAt,
        Instant nextSourceCheckAt,
        Instant sourceReadyAt,
        Instant completedAt,
        Instant failedAt,
        Instant createdAt,
        Instant updatedAt
    ) {
    }

    public record DailyRunDetail(
        DailyRunSummary run,
        Map<String, Long> symbolStatusCounts
    ) {
    }

    public record DailySymbolRunPage(
        Long runId,
        List<DailySymbolRunSummary> items,
        Pagination pagination
    ) {
    }

    public record DailySymbolRunSummary(
        Long id,
        Long runId,
        String exchange,
        String marketType,
        String symbol,
        String displayName,
        String status,
        int sourceCheckAttemptCount,
        int expectedFileCount,
        int readyFileCount,
        int missingFileCount,
        int checkErrorFileCount,
        int pipelineAttemptCount,
        int consecutivePipelineFailureCount,
        int pipelineFailureLimit,
        int importedFileCount,
        int failedFileCount,
        long sourceCandleRowCount,
        int aggregatedRowCount,
        long generatedFeatureCount,
        long affectedFeatureCount,
        long skippedFeatureCount,
        long featureRowCount,
        long totalProcessedRowCount,
        String failureStage,
        String errorMessage,
        Instant lastSourceCheckedAt,
        Instant nextSourceCheckAt,
        Instant sourceReadyAt,
        Instant pipelineLeaseUntil,
        Instant completedAt,
        Instant failedAt,
        Instant retryExhaustedAt,
        Instant updatedAt
    ) {
    }

    public record DailySymbolRunDetail(
        DailySymbolRunSummary symbolRun,
        StageTimeline timeline,
        List<ExpectedFile> expectedFiles
    ) {
    }

    public record StageTimeline(
        Instant ingestionStartedAt,
        Instant ingestionCompletedAt,
        Instant aggregationStartedAt,
        Instant aggregationCompletedAt,
        Instant featureStartedAt,
        Instant featureCompletedAt,
        Long featurePreparationDurationMs,
        Long featureQueueDurationMs,
        Long featureWriteDurationMs
    ) {
        public StageTimeline(Instant ingestionStartedAt, Instant ingestionCompletedAt,
            Instant aggregationStartedAt, Instant aggregationCompletedAt,
            Instant featureStartedAt, Instant featureCompletedAt) {
            this(ingestionStartedAt, ingestionCompletedAt, aggregationStartedAt, aggregationCompletedAt,
                featureStartedAt, featureCompletedAt, null, null, null);
        }
    }

    public record ExpectedFile(
        Long id,
        String interval,
        String status,
        Instant checkedAt,
        String checkErrorMessage,
        String sourceUrl,
        String checksumUrl,
        DataFile dataFile
    ) {
    }

    public record DataFile(
        Long id,
        String status,
        int attemptCount,
        Integer rowCount,
        Integer importedRowCount,
        int deduplicatedRowCount,
        String ingestionWarningMessage,
        String errorMessage,
        Long fileSizeBytes,
        Instant discoveredAt,
        Instant downloadedAt,
        Instant claimedAt,
        Instant leaseUntil,
        Instant nextAttemptAt,
        Instant importedAt,
        Instant updatedAt
    ) {
    }

    public record SymbolLifecycleSummary(
        Instant asOf,
        String observationZone,
        long activeSymbolCount,
        long notTradingSymbolCount,
        long unsupportedCandidateCount,
        long unsupportedCompletedCount
    ) {
    }

    public record SymbolLifecyclePage(
        Instant asOf,
        String observationZone,
        String category,
        List<SymbolLifecycleItem> items,
        Pagination pagination
    ) {
    }

    public record SymbolLifecycleEventSummary(
        LocalDate targetDay,
        long newSymbolCount,
        long unsupportedCompletedCount
    ) {
    }

    public record SymbolLifecycleEventPage(
        LocalDate targetDay,
        String eventType,
        List<SymbolLifecycleEventItem> items,
        Pagination pagination
    ) {
    }

    public record SymbolLifecycleEventItem(
        Long eventId,
        String eventType,
        LocalDate targetDay,
        Long runId,
        Long symbolId,
        String exchange,
        String marketType,
        String symbol,
        String displayName,
        Instant occurredAt,
        String reasonCode
    ) {
    }

    public record SymbolLifecycleItem(
        Long symbolId,
        String lifecycleCategory,
        String exchange,
        String marketType,
        String symbol,
        String displayName,
        String status,
        String providerStatus,
        int missingObservationCount,
        LocalDate lastMissingObservationDate,
        Instant firstSeenAt,
        Instant lastSeenAt,
        Instant statusObservedAt,
        String reasonCode
    ) {
    }

    public record Error(
        String code,
        String message,
        Map<String, Object> details
    ) {
    }
}
