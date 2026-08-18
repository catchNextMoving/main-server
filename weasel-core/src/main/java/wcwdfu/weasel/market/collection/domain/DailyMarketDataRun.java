package wcwdfu.weasel.market.collection.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(
    name = "daily_market_data_run",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_daily_market_data_run_target_scope",
        columnNames = {"target_day", "scope_key"}
    )
)
public class DailyMarketDataRun {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "target_day", nullable = false)
    private LocalDate targetDay;

    @Column(name = "scope_key", nullable = false, length = 200)
    private String scopeKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private DailyMarketDataRunStatus status;

    @Column(name = "source_delay_warning_attempts", nullable = false)
    private int sourceDelayWarningAttempts;

    @Column(name = "source_stale_attempts", nullable = false)
    private int sourceStaleAttempts;

    @Column(name = "pipeline_failure_limit", nullable = false)
    private int pipelineFailureLimit;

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

    @Column(name = "first_source_checked_at")
    private Instant firstSourceCheckedAt;

    @Column(name = "last_source_checked_at")
    private Instant lastSourceCheckedAt;

    @Column(name = "source_ready_at")
    private Instant sourceReadyAt;

    @Column(name = "source_publication_started_at")
    private Instant sourcePublicationStartedAt;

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

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "failed_at")
    private Instant failedAt;

    @Column(name = "failure_stage", length = 40)
    private String failureStage;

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

    protected DailyMarketDataRun() {
    }

    public DailyMarketDataRun(
        LocalDate targetDay,
        String scopeKey,
        int sourceDelayWarningAttempts,
        int sourceStaleAttempts,
        int pipelineFailureLimit,
        int expectedFileCount
    ) {
        if (sourceDelayWarningAttempts < 1) {
            throw new IllegalArgumentException("sourceDelayWarningAttempts must be greater than zero.");
        }
        if (sourceStaleAttempts <= sourceDelayWarningAttempts) {
            throw new IllegalArgumentException("sourceStaleAttempts must be greater than sourceDelayWarningAttempts.");
        }
        if (pipelineFailureLimit < 1) {
            throw new IllegalArgumentException("pipelineFailureLimit must be greater than zero.");
        }
        if (expectedFileCount < 1) {
            throw new IllegalArgumentException("expectedFileCount must be greater than zero.");
        }
        this.targetDay = targetDay;
        this.scopeKey = scopeKey;
        this.status = DailyMarketDataRunStatus.PREPARING;
        this.sourceDelayWarningAttempts = sourceDelayWarningAttempts;
        this.sourceStaleAttempts = sourceStaleAttempts;
        this.pipelineFailureLimit = pipelineFailureLimit;
        this.expectedFileCount = expectedFileCount;
        this.missingFileCount = expectedFileCount;
    }

    public Long getId() {
        return id;
    }

    public LocalDate getTargetDay() {
        return targetDay;
    }

    public String getScopeKey() {
        return scopeKey;
    }

    public DailyMarketDataRunStatus getStatus() {
        return status;
    }

    public int getSourceDelayWarningAttempts() {
        return sourceDelayWarningAttempts;
    }

    public int getSourceStaleAttempts() {
        return sourceStaleAttempts;
    }

    public int getPipelineFailureLimit() {
        return pipelineFailureLimit;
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

    public Instant getSourceReadyAt() {
        return sourceReadyAt;
    }

    public Instant getSourcePublicationStartedAt() {
        return sourcePublicationStartedAt;
    }

    public Instant getNextSourceCheckAt() {
        return nextSourceCheckAt;
    }

    public Instant getFirstSourceCheckedAt() {
        return firstSourceCheckedAt;
    }

    public Instant getLastSourceCheckedAt() {
        return lastSourceCheckedAt;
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
        return status != DailyMarketDataRunStatus.COMPLETED
            && status != DailyMarketDataRunStatus.STALE
            && status != DailyMarketDataRunStatus.RETRY_EXHAUSTED
            && (missingFileCount > 0 || checkErrorFileCount > 0)
            && (nextSourceCheckAt == null || !nextSourceCheckAt.isAfter(now));
    }

    public void recordSourceCheck(
        int readyFileCount,
        boolean publicationDetected,
        Instant checkedAt,
        Duration retryInterval
    ) {
        recordSourceCheck(
            readyFileCount,
            expectedFileCount - readyFileCount,
            0,
            publicationDetected,
            checkedAt,
            retryInterval
        );
    }

    public void recordSourceCheck(
        int readyFileCount,
        int missingFileCount,
        int checkErrorFileCount,
        boolean publicationDetected,
        Instant checkedAt,
        Duration retryInterval
    ) {
        validateSourceFileCounts(readyFileCount, missingFileCount, checkErrorFileCount);
        if (retryInterval.isZero() || retryInterval.isNegative()) {
            throw new IllegalArgumentException("retryInterval must be greater than zero.");
        }
        this.readyFileCount = readyFileCount;
        this.missingFileCount = missingFileCount;
        this.checkErrorFileCount = checkErrorFileCount;
        if (firstSourceCheckedAt == null) {
            firstSourceCheckedAt = checkedAt;
        }
        lastSourceCheckedAt = checkedAt;
        errorMessage = null;
        if (publicationDetected && sourcePublicationStartedAt == null) {
            sourcePublicationStartedAt = checkedAt;
        }

        if (sourcePublicationStartedAt == null) {
            status = DailyMarketDataRunStatus.WAITING_SOURCE;
            nextSourceCheckAt = checkedAt.plus(retryInterval);
            return;
        }

        if (missingFileCount == 0 && checkErrorFileCount > 0) {
            status = DailyMarketDataRunStatus.WAITING_SOURCE;
            errorMessage = "One or more Binance daily source checks failed and will be retried.";
            nextSourceCheckAt = checkedAt.plus(retryInterval);
            return;
        }

        sourceCheckAttemptCount++;

        if (missingFileCount == 0 && checkErrorFileCount == 0) {
            status = DailyMarketDataRunStatus.READY;
            sourceReadyAt = checkedAt;
            nextSourceCheckAt = null;
            return;
        }
        if (sourceCheckAttemptCount >= sourceStaleAttempts) {
            status = DailyMarketDataRunStatus.STALE;
            errorMessage = "Binance daily source publication remained incomplete through the configured stale threshold.";
            nextSourceCheckAt = null;
            return;
        }
        if (sourceCheckAttemptCount >= sourceDelayWarningAttempts) {
            status = DailyMarketDataRunStatus.SOURCE_NOT_READY;
            errorMessage = "Binance daily source publication is delayed beyond the configured warning threshold.";
            nextSourceCheckAt = checkedAt.plus(retryInterval);
            return;
        }
        status = DailyMarketDataRunStatus.WAITING_SOURCE;
        nextSourceCheckAt = checkedAt.plus(retryInterval);
    }

    private void validateSourceFileCounts(
        int readyFileCount,
        int missingFileCount,
        int checkErrorFileCount
    ) {
        if (readyFileCount < 0 || missingFileCount < 0 || checkErrorFileCount < 0
            || readyFileCount + missingFileCount + checkErrorFileCount != expectedFileCount) {
            throw new IllegalArgumentException("Source file counts must be non-negative and total expectedFileCount.");
        }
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
            throw new IllegalStateException("Daily pipeline can start only after every source file is ready.");
        }
        if (pipelineExecutionToken != null
            && pipelineLeaseUntil != null
            && pipelineLeaseUntil.isAfter(claimedAt)) {
            throw new IllegalStateException("Daily pipeline is already running with an active lease.");
        }
        if (executionToken == null || executionToken.isBlank() || leaseUntil == null || !leaseUntil.isAfter(claimedAt)) {
            throw new IllegalArgumentException("A valid pipeline execution token and lease are required.");
        }

        pipelineExecutionToken = executionToken;
        pipelineLeaseUntil = leaseUntil;
        pipelineAttemptCount++;
        failedAt = null;
        failureStage = null;
        errorMessage = null;
        status = nextIncompleteStage();
        markStageStarted(status, claimedAt);
        return true;
    }

    public void completeIngestion(
        String executionToken,
        int importedFileCount,
        int failedFileCount,
        Instant completedAt,
        Instant nextLeaseUntil
    ) {
        requireOwnedStage(executionToken, DailyMarketDataRunStatus.INGESTING);
        if (importedFileCount != expectedFileCount || failedFileCount != 0) {
            throw new IllegalStateException("Every expected daily file must be imported before aggregation.");
        }
        this.importedFileCount = importedFileCount;
        this.failedFileCount = failedFileCount;
        ingestionCompletedAt = completedAt;
        status = DailyMarketDataRunStatus.AGGREGATING;
        aggregationStartedAt = completedAt;
        pipelineLeaseUntil = nextLeaseUntil;
    }

    public void recordIngestionProgress(
        String executionToken,
        int importedFileCount,
        int failedFileCount
    ) {
        requireOwnedStage(executionToken, DailyMarketDataRunStatus.INGESTING);
        if (importedFileCount < 0 || failedFileCount < 0 || importedFileCount + failedFileCount > expectedFileCount) {
            throw new IllegalArgumentException("Ingestion progress counts are outside the expected file count.");
        }
        this.importedFileCount = importedFileCount;
        this.failedFileCount = failedFileCount;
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
        requireOwnedStage(executionToken, DailyMarketDataRunStatus.GENERATING_FEATURES);
        if (generatedFeatureCount < 0 || affectedFeatureCount < 0 || skippedFeatureCount < 0) {
            throw new IllegalArgumentException("Feature result counts must not be negative.");
        }
        this.generatedFeatureCount = generatedFeatureCount;
        this.affectedFeatureCount = affectedFeatureCount;
        this.skippedFeatureCount = skippedFeatureCount;
        featureCompletedAt = completedAt;
        this.completedAt = completedAt;
        status = DailyMarketDataRunStatus.COMPLETED;
        releasePipelineLease();
    }

    public void failPipeline(String executionToken, String errorMessage, Instant failedAt) {
        requireExecutionToken(executionToken);
        failureStage = status.name();
        status = DailyMarketDataRunStatus.FAILED;
        this.errorMessage = errorMessage;
        this.failedAt = failedAt;
        releasePipelineLease();
    }

    public void summarizeSymbolRuns(
        DailyMarketDataSymbolRunSummary summary,
        Instant summarizedAt
    ) {
        int symbolRunCount = summary.symbolRunCount();
        int completedSymbolCount = summary.completedSymbolCount();
        int staleSymbolCount = summary.staleSymbolCount();
        int failedSymbolCount = summary.failedSymbolCount();
        int retryExhaustedSymbolCount = summary.retryExhaustedSymbolCount();
        int activeSymbolCount = summary.activeSymbolCount();
        if (symbolRunCount < 1
            || completedSymbolCount < 0
            || staleSymbolCount < 0
            || failedSymbolCount < 0
            || retryExhaustedSymbolCount < 0
            || activeSymbolCount < 0
            || completedSymbolCount + staleSymbolCount + failedSymbolCount
                + retryExhaustedSymbolCount + activeSymbolCount > symbolRunCount) {
            throw new IllegalArgumentException("Invalid daily symbol run summary counts.");
        }
        this.importedFileCount = summary.importedFileCount();
        this.failedFileCount = summary.failedFileCount();
        this.sourceCandleRowCount = summary.sourceCandleRowCount();
        this.aggregatedRowCount = summary.aggregatedRowCount();
        this.generatedFeatureCount = summary.generatedFeatureCount();
        this.affectedFeatureCount = summary.affectedFeatureCount();
        this.skippedFeatureCount = summary.skippedFeatureCount();
        pipelineExecutionToken = null;
        pipelineLeaseUntil = null;

        if (completedSymbolCount == symbolRunCount) {
            status = DailyMarketDataRunStatus.COMPLETED;
            completedAt = summarizedAt;
            failedAt = null;
            failureStage = null;
            errorMessage = null;
            return;
        }
        if (failedSymbolCount > 0) {
            status = DailyMarketDataRunStatus.FAILED;
            failedAt = summarizedAt;
            failureStage = "SYMBOL_PIPELINE";
            errorMessage = failedSymbolCount + " symbol pipeline(s) failed.";
            return;
        }
        if (completedSymbolCount + staleSymbolCount + retryExhaustedSymbolCount == symbolRunCount
            && retryExhaustedSymbolCount > 0) {
            status = DailyMarketDataRunStatus.RETRY_EXHAUSTED;
            failedAt = summarizedAt;
            failureStage = "SYMBOL_PIPELINE";
            errorMessage = retryExhaustedSymbolCount + " symbol pipeline(s) exhausted automatic retries.";
            return;
        }
        if (completedSymbolCount + staleSymbolCount == symbolRunCount) {
            status = DailyMarketDataRunStatus.STALE;
            failedAt = null;
            failureStage = null;
            errorMessage = staleSymbolCount + " symbol source group(s) reached the stale threshold.";
            return;
        }
        failedAt = null;
        failureStage = null;
        if (missingFileCount == 0 && checkErrorFileCount == 0 && activeSymbolCount > 0) {
            status = DailyMarketDataRunStatus.READY;
            errorMessage = null;
        } else if (missingFileCount == 0 && checkErrorFileCount > 0) {
            status = DailyMarketDataRunStatus.WAITING_SOURCE;
            errorMessage = "One or more Binance daily source checks failed and will be retried.";
        } else if (sourceCheckAttemptCount >= sourceDelayWarningAttempts) {
            status = DailyMarketDataRunStatus.SOURCE_NOT_READY;
            errorMessage = "One or more symbol source groups are delayed beyond the warning threshold.";
        } else {
            status = DailyMarketDataRunStatus.WAITING_SOURCE;
            errorMessage = null;
        }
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
            throw new IllegalStateException("Daily pipeline stage mismatch. expected=" + expectedStatus + ", actual=" + status);
        }
    }

    private void requireExecutionToken(String executionToken) {
        if (pipelineExecutionToken == null || !pipelineExecutionToken.equals(executionToken)) {
            throw new IllegalStateException("Daily pipeline execution token does not own this run.");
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
