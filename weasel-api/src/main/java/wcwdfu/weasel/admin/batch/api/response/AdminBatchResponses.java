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

    public record DailyRunSummary(
        Long id,
        LocalDate targetDay,
        String scopeKey,
        String status,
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
        int pipelineAttemptCount,
        int aggregatedRowCount,
        long generatedFeatureCount,
        long affectedFeatureCount,
        long skippedFeatureCount,
        String failureStage,
        String errorMessage,
        Instant firstSourceCheckedAt,
        Instant lastSourceCheckedAt,
        Instant nextSourceCheckAt,
        Instant sourceReadyAt,
        Instant ingestionStartedAt,
        Instant ingestionCompletedAt,
        Instant aggregationStartedAt,
        Instant aggregationCompletedAt,
        Instant featureStartedAt,
        Instant featureCompletedAt,
        Instant completedAt,
        Instant failedAt,
        Instant pipelineLeaseUntil,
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
        int aggregatedRowCount,
        long generatedFeatureCount,
        long affectedFeatureCount,
        long skippedFeatureCount,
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
        Instant featureCompletedAt
    ) {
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
        String errorMessage,
        String storagePath,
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
        LocalDate observedOn,
        String observationZone,
        long newSymbolCount,
        long activeSymbolCount,
        long unsupportedCandidateCount,
        long unsupportedCompletedCount
    ) {
    }

    public record SymbolLifecyclePage(
        String category,
        LocalDate observedOn,
        String observationZone,
        List<SymbolLifecycleItem> items,
        Pagination pagination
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
