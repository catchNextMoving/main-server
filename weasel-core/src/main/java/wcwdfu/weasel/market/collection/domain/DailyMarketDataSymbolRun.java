package wcwdfu.weasel.market.collection.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Instant;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;

@Entity
@Table(
    name = "daily_market_data_symbol_run",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_daily_market_data_symbol_run_target",
        columnNames = {"daily_run_id", "market_symbol_id"}
    )
)
public class DailyMarketDataSymbolRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "daily_run_id", nullable = false)
    private DailyMarketDataRun dailyRun;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    private MarketSymbol marketSymbol;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private DailyMarketDataRunStatus status;

    @Column(name = "source_check_attempt_count", nullable = false)
    private int sourceCheckAttemptCount;

    @Column(name = "expected_file_count", nullable = false)
    private int expectedFileCount;

    @Column(name = "ready_file_count", nullable = false)
    private int readyFileCount;

    @Column(name = "missing_file_count", nullable = false)
    private int missingFileCount;

    @Column(name = "check_error_file_count", nullable = false)
    private int checkErrorFileCount;

    @Column(name = "last_source_checked_at")
    private Instant lastSourceCheckedAt;

    @Column(name = "source_ready_at")
    private Instant sourceReadyAt;

    @Column(name = "next_source_check_at")
    private Instant nextSourceCheckAt;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Column(name = "pipeline_execution_token", length = 36)
    private String pipelineExecutionToken;

    @Column(name = "pipeline_lease_until")
    private Instant pipelineLeaseUntil;

    @Column(name = "pipeline_attempt_count", nullable = false)
    private int pipelineAttemptCount;

    @Column(name = "ingestion_started_at")
    private Instant ingestionStartedAt;

    @Column(name = "ingestion_completed_at")
    private Instant ingestionCompletedAt;

    @Column(name = "aggregation_started_at")
    private Instant aggregationStartedAt;

    @Column(name = "aggregation_completed_at")
    private Instant aggregationCompletedAt;

    @Column(name = "feature_started_at")
    private Instant featureStartedAt;

    @Column(name = "feature_completed_at")
    private Instant featureCompletedAt;

    @Column(name = "feature_preparation_duration_ms")
    private Long featurePreparationDurationMs;

    @Column(name = "feature_queue_duration_ms")
    private Long featureQueueDurationMs;

    @Column(name = "feature_write_duration_ms")
    private Long featureWriteDurationMs;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "failed_at")
    private Instant failedAt;

    @Column(name = "failure_stage", length = 40)
    private String failureStage;

    @Column(name = "consecutive_pipeline_failure_count", nullable = false)
    private int consecutivePipelineFailureCount;

    @Column(name = "retry_exhausted_at")
    private Instant retryExhaustedAt;

    @Column(name = "imported_file_count", nullable = false)
    private int importedFileCount;

    @Column(name = "failed_file_count", nullable = false)
    private int failedFileCount;

    @Column(name = "source_candle_row_count", nullable = false)
    private long sourceCandleRowCount;

    @Column(name = "aggregated_row_count", nullable = false)
    private int aggregatedRowCount;

    @Column(name = "generated_feature_count", nullable = false)
    private long generatedFeatureCount;

    @Column(name = "affected_feature_count", nullable = false)
    private long affectedFeatureCount;

    @Column(name = "skipped_feature_count", nullable = false)
    private long skippedFeatureCount;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected DailyMarketDataSymbolRun() {
    }

    public DailyMarketDataSymbolRun(
        DailyMarketDataRun dailyRun,
        MarketSymbol marketSymbol,
        int expectedFileCount
    ) {
        if (expectedFileCount < 1) {
            throw new IllegalArgumentException("expectedFileCount must be greater than zero.");
        }
        this.dailyRun = dailyRun;
        this.marketSymbol = marketSymbol;
        this.status = DailyMarketDataRunStatus.PREPARING;
        this.expectedFileCount = expectedFileCount;
        this.missingFileCount = expectedFileCount;
    }

    public Long getId() {
        return id;
    }

    public Long getFeaturePreparationDurationMs() { return featurePreparationDurationMs; }

    public Long getFeatureQueueDurationMs() { return featureQueueDurationMs; }

    public Long getFeatureWriteDurationMs() { return featureWriteDurationMs; }

    public DailyMarketDataRun getDailyRun() {
        return dailyRun;
    }

    public MarketSymbol getMarketSymbol() {
        return marketSymbol;
    }

    public DailyMarketDataRunStatus getStatus() {
        return status;
    }

    public int getSourceCheckAttemptCount() {
        return sourceCheckAttemptCount;
    }

    public int getExpectedFileCount() {
        return expectedFileCount;
    }

    public int getReadyFileCount() {
        return readyFileCount;
    }

    public int getMissingFileCount() {
        return missingFileCount;
    }

    public int getCheckErrorFileCount() {
        return checkErrorFileCount;
    }

    public Instant getNextSourceCheckAt() {
        return nextSourceCheckAt;
    }

    public Instant getLastSourceCheckedAt() {
        return lastSourceCheckedAt;
    }

    public Instant getSourceReadyAt() {
        return sourceReadyAt;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public String getPipelineExecutionToken() {
        return pipelineExecutionToken;
    }

    public Instant getPipelineLeaseUntil() {
        return pipelineLeaseUntil;
    }

    public int getPipelineAttemptCount() {
        return pipelineAttemptCount;
    }

    public Instant getIngestionStartedAt() {
        return ingestionStartedAt;
    }

    public Instant getIngestionCompletedAt() {
        return ingestionCompletedAt;
    }

    public Instant getAggregationStartedAt() {
        return aggregationStartedAt;
    }

    public Instant getAggregationCompletedAt() {
        return aggregationCompletedAt;
    }

    public Instant getFeatureStartedAt() {
        return featureStartedAt;
    }

    public Instant getFeatureCompletedAt() {
        return featureCompletedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Instant getFailedAt() {
        return failedAt;
    }

    public String getFailureStage() {
        return failureStage;
    }

    public int getConsecutivePipelineFailureCount() {
        return consecutivePipelineFailureCount;
    }

    public int getPipelineFailureLimit() {
        return dailyRun.getPipelineFailureLimit();
    }

    public Instant getRetryExhaustedAt() {
        return retryExhaustedAt;
    }

    public int getImportedFileCount() {
        return importedFileCount;
    }

    public int getFailedFileCount() {
        return failedFileCount;
    }

    public long getSourceCandleRowCount() {
        return sourceCandleRowCount;
    }

    public int getAggregatedRowCount() {
        return aggregatedRowCount;
    }

    public long getGeneratedFeatureCount() {
        return generatedFeatureCount;
    }

    public long getAffectedFeatureCount() {
        return affectedFeatureCount;
    }

    public long getSkippedFeatureCount() {
        return skippedFeatureCount;
    }

    public long getFeatureRowCount() {
        return generatedFeatureCount + skippedFeatureCount;
    }

    public long getTotalProcessedRowCount() {
        return sourceCandleRowCount + aggregatedRowCount + getFeatureRowCount();
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public boolean canCheckSource(Instant now) {
        return (status == DailyMarketDataRunStatus.PREPARING
            || status == DailyMarketDataRunStatus.WAITING_SOURCE
            || status == DailyMarketDataRunStatus.SOURCE_NOT_READY)
            && (nextSourceCheckAt == null || !nextSourceCheckAt.isAfter(now));
    }

    public void recordSourceCheck(
        int readyFileCount,
        int sourceAttemptCount,
        boolean publicationStarted,
        int warningAttempts,
        int staleAttempts,
        Instant checkedAt,
        Instant nextCheckAt
    ) {
        recordSourceCheck(
            readyFileCount,
            expectedFileCount - readyFileCount,
            0,
            sourceAttemptCount,
            publicationStarted,
            warningAttempts,
            staleAttempts,
            checkedAt,
            nextCheckAt
        );
    }

    public void recordSourceCheck(
        int readyFileCount,
        int missingFileCount,
        int checkErrorFileCount,
        int sourceAttemptCount,
        boolean publicationStarted,
        int warningAttempts,
        int staleAttempts,
        Instant checkedAt,
        Instant nextCheckAt
    ) {
        if (!canCheckSource(checkedAt)) {
            return;
        }
        if (readyFileCount < 0 || missingFileCount < 0 || checkErrorFileCount < 0
            || readyFileCount + missingFileCount + checkErrorFileCount != expectedFileCount) {
            throw new IllegalArgumentException("Source file counts must be non-negative and total expectedFileCount.");
        }
        this.readyFileCount = readyFileCount;
        this.missingFileCount = missingFileCount;
        this.checkErrorFileCount = checkErrorFileCount;
        lastSourceCheckedAt = checkedAt;
        errorMessage = null;

        if (!publicationStarted) {
            status = DailyMarketDataRunStatus.WAITING_SOURCE;
            nextSourceCheckAt = nextCheckAt;
            return;
        }

        if (missingFileCount == 0 && checkErrorFileCount == 0) {
            sourceCheckAttemptCount = sourceAttemptCount;
            status = DailyMarketDataRunStatus.READY;
            sourceReadyAt = checkedAt;
            nextSourceCheckAt = null;
            return;
        }
        if (missingFileCount == 0) {
            status = DailyMarketDataRunStatus.WAITING_SOURCE;
            errorMessage = "One or more source file checks failed and will be retried.";
            nextSourceCheckAt = nextCheckAt;
            return;
        }

        sourceCheckAttemptCount = sourceAttemptCount;
        if (sourceCheckAttemptCount >= staleAttempts) {
            status = DailyMarketDataRunStatus.STALE;
            errorMessage = "One or more symbol source files remained incomplete through the stale threshold.";
            nextSourceCheckAt = null;
            return;
        }
        if (sourceCheckAttemptCount >= warningAttempts) {
            status = DailyMarketDataRunStatus.SOURCE_NOT_READY;
            errorMessage = "One or more symbol source files are delayed beyond the warning threshold.";
        } else {
            status = DailyMarketDataRunStatus.WAITING_SOURCE;
        }
        nextSourceCheckAt = nextCheckAt;
    }

    public boolean claimPipeline(String executionToken, Instant claimedAt, Instant leaseUntil) {
        if (status == DailyMarketDataRunStatus.COMPLETED
            || status == DailyMarketDataRunStatus.RETRY_EXHAUSTED) {
            return false;
        }
        if (status != DailyMarketDataRunStatus.READY
            && status != DailyMarketDataRunStatus.INGESTING
            && status != DailyMarketDataRunStatus.AGGREGATING
            && status != DailyMarketDataRunStatus.GENERATING_FEATURES
            && status != DailyMarketDataRunStatus.FAILED) {
            return false;
        }
        if (pipelineExecutionToken != null
            && pipelineLeaseUntil != null
            && pipelineLeaseUntil.isAfter(claimedAt)) {
            return false;
        }
        if (executionToken == null || executionToken.isBlank() || leaseUntil == null || !leaseUntil.isAfter(claimedAt)) {
            throw new IllegalArgumentException("A valid pipeline execution token and lease are required.");
        }

        pipelineExecutionToken = executionToken;
        pipelineLeaseUntil = leaseUntil;
        pipelineAttemptCount++;
        status = nextIncompleteStage();
        markStageStarted(status, claimedAt);
        return true;
    }

    public void recordIngestionProgress(
        String executionToken,
        int importedFileCount,
        int failedFileCount,
        long sourceCandleRowCount
    ) {
        requireOwnedStage(executionToken, DailyMarketDataRunStatus.INGESTING);
        if (importedFileCount < 0 || failedFileCount < 0 || importedFileCount + failedFileCount > expectedFileCount) {
            throw new IllegalArgumentException("Ingestion progress counts are outside the expected file count.");
        }
        if (sourceCandleRowCount < 0) {
            throw new IllegalArgumentException("sourceCandleRowCount must not be negative.");
        }
        this.importedFileCount = importedFileCount;
        this.failedFileCount = failedFileCount;
        this.sourceCandleRowCount = sourceCandleRowCount;
    }

    public void completeIngestion(
        String executionToken,
        int importedFileCount,
        int failedFileCount,
        long sourceCandleRowCount,
        Instant completedAt,
        Instant nextLeaseUntil
    ) {
        requireOwnedStage(executionToken, DailyMarketDataRunStatus.INGESTING);
        if (importedFileCount != expectedFileCount || failedFileCount != 0) {
            throw new IllegalStateException("Every expected symbol file must be imported before aggregation.");
        }
        this.importedFileCount = importedFileCount;
        this.failedFileCount = failedFileCount;
        if (sourceCandleRowCount < 0) {
            throw new IllegalArgumentException("sourceCandleRowCount must not be negative.");
        }
        this.sourceCandleRowCount = sourceCandleRowCount;
        ingestionCompletedAt = completedAt;
        clearPipelineFailure();
        status = DailyMarketDataRunStatus.AGGREGATING;
        aggregationStartedAt = completedAt;
        pipelineLeaseUntil = nextLeaseUntil;
    }

    public void completeAggregation(
        String executionToken,
        int aggregatedRowCount,
        Instant completedAt,
        Instant nextLeaseUntil
    ) {
        requireOwnedStage(executionToken, DailyMarketDataRunStatus.AGGREGATING);
        if (aggregatedRowCount < 0) {
            throw new IllegalArgumentException("aggregatedRowCount must not be negative.");
        }
        this.aggregatedRowCount = aggregatedRowCount;
        aggregationCompletedAt = completedAt;
        clearPipelineFailure();
        status = DailyMarketDataRunStatus.GENERATING_FEATURES;
        featureStartedAt = completedAt;
        pipelineLeaseUntil = nextLeaseUntil;
    }

    public void completeFeatures(
        String executionToken,
        long generatedFeatureCount,
        long affectedFeatureCount,
        long skippedFeatureCount,
        Instant completedAt
    ) {
        completeFeatures(executionToken, generatedFeatureCount, affectedFeatureCount, skippedFeatureCount, completedAt, null);
    }

    public void completeFeatures(String executionToken, long generatedFeatureCount, long affectedFeatureCount,
        long skippedFeatureCount, Instant completedAt, FeatureStageDurations durations) {
        requireOwnedStage(executionToken, DailyMarketDataRunStatus.GENERATING_FEATURES);
        if (generatedFeatureCount < 0 || affectedFeatureCount < 0 || skippedFeatureCount < 0) {
            throw new IllegalArgumentException("Feature result counts must not be negative.");
        }
        this.generatedFeatureCount = generatedFeatureCount;
        this.affectedFeatureCount = affectedFeatureCount;
        this.skippedFeatureCount = skippedFeatureCount;
        featurePreparationDurationMs = durations == null ? null : durations.preparationMs();
        featureQueueDurationMs = durations == null ? null : durations.queueMs();
        featureWriteDurationMs = durations == null ? null : durations.writeMs();
        featureCompletedAt = completedAt;
        this.completedAt = completedAt;
        clearPipelineFailure();
        status = DailyMarketDataRunStatus.COMPLETED;
        releasePipelineLease();
    }

    public void failPipeline(String executionToken, String message, Instant failedAt) {
        requireExecutionToken(executionToken);
        String failedStage = status.name();
        consecutivePipelineFailureCount = failedStage.equals(failureStage)
            ? consecutivePipelineFailureCount + 1
            : 1;
        failureStage = failedStage;
        if (consecutivePipelineFailureCount >= dailyRun.getPipelineFailureLimit()) {
            status = DailyMarketDataRunStatus.RETRY_EXHAUSTED;
            retryExhaustedAt = failedAt;
        } else {
            status = DailyMarketDataRunStatus.FAILED;
            retryExhaustedAt = null;
        }
        errorMessage = message;
        this.failedAt = failedAt;
        releasePipelineLease();
    }

    private void clearPipelineFailure() {
        consecutivePipelineFailureCount = 0;
        failureStage = null;
        errorMessage = null;
        failedAt = null;
        retryExhaustedAt = null;
    }

    private DailyMarketDataRunStatus nextIncompleteStage() {
        if (ingestionCompletedAt == null) {
            return DailyMarketDataRunStatus.INGESTING;
        }
        if (aggregationCompletedAt == null) {
            return DailyMarketDataRunStatus.AGGREGATING;
        }
        if (featureCompletedAt == null) {
            return DailyMarketDataRunStatus.GENERATING_FEATURES;
        }
        return DailyMarketDataRunStatus.COMPLETED;
    }

    private void markStageStarted(DailyMarketDataRunStatus stage, Instant startedAt) {
        switch (stage) {
            case INGESTING -> ingestionStartedAt = startedAt;
            case AGGREGATING -> aggregationStartedAt = startedAt;
            case GENERATING_FEATURES -> featureStartedAt = startedAt;
            default -> {
            }
        }
    }

    private void requireOwnedStage(String executionToken, DailyMarketDataRunStatus expectedStatus) {
        requireExecutionToken(executionToken);
        if (status != expectedStatus) {
            throw new IllegalStateException("Symbol pipeline stage mismatch. expected=" + expectedStatus + ", actual=" + status);
        }
    }

    private void requireExecutionToken(String executionToken) {
        if (pipelineExecutionToken == null || !pipelineExecutionToken.equals(executionToken)) {
            throw new IllegalStateException("Symbol pipeline execution token does not own this run.");
        }
    }

    private void releasePipelineLease() {
        pipelineExecutionToken = null;
        pipelineLeaseUntil = null;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        updatedAt = Instant.now();
    }
}
