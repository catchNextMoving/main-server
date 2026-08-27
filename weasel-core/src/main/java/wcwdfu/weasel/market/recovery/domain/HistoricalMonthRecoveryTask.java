package wcwdfu.weasel.market.recovery.domain;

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
import java.time.LocalDate;
import java.time.YearMonth;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;

@Entity
@Table(
    name = "historical_month_recovery_task",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_historical_month_recovery_task_target",
        columnNames = {"market_symbol_id", "target_month"}
    )
)
public class HistoricalMonthRecoveryTask {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    private MarketSymbol marketSymbol;

    @Column(name = "target_month", nullable = false)
    private LocalDate targetMonth;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private HistoricalMonthRecoveryStatus status;

    @Column(name = "expected_file_count", nullable = false)
    private int expectedFileCount;

    @Column(name = "available_file_count", nullable = false)
    private int availableFileCount;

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

    @Column(name = "pipeline_execution_token", length = 36)
    private String pipelineExecutionToken;

    @Column(name = "pipeline_lease_until")
    private Instant pipelineLeaseUntil;

    @Column(name = "pipeline_attempt_count", nullable = false)
    private int pipelineAttemptCount;

    @Column(name = "ingestion_completed_at")
    private Instant ingestionCompletedAt;

    @Column(name = "aggregation_completed_at")
    private Instant aggregationCompletedAt;

    @Column(name = "feature_completed_at")
    private Instant featureCompletedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "failed_at")
    private Instant failedAt;

    @Column(name = "failure_stage", length = 40)
    private String failureStage;

    @Column(name = "error_message", columnDefinition = "text")
    private String errorMessage;

    @Version
    @Column(nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected HistoricalMonthRecoveryTask() {
    }

    public HistoricalMonthRecoveryTask(MarketSymbol marketSymbol, YearMonth targetMonth, int expectedFileCount) {
        if (expectedFileCount < 1) throw new IllegalArgumentException("expectedFileCount must be greater than zero.");
        this.marketSymbol = marketSymbol;
        this.targetMonth = targetMonth.atDay(1);
        this.expectedFileCount = expectedFileCount;
        this.status = HistoricalMonthRecoveryStatus.SOURCE_INCOMPLETE;
    }

    public Long getId() {
        return id;
    }

    public MarketSymbol getMarketSymbol() {
        return marketSymbol;
    }

    public YearMonth getTargetMonth() {
        return YearMonth.from(targetMonth);
    }

    public HistoricalMonthRecoveryStatus getStatus() {
        return status;
    }

    public int getExpectedFileCount() {
        return expectedFileCount;
    }

    public int getAvailableFileCount() {
        return availableFileCount;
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

    public Instant getPipelineLeaseUntil() {
        return pipelineLeaseUntil;
    }

    public int getPipelineAttemptCount() {
        return pipelineAttemptCount;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public Instant getIngestionCompletedAt() {
        return ingestionCompletedAt;
    }

    public Instant getAggregationCompletedAt() {
        return aggregationCompletedAt;
    }

    public Instant getFeatureCompletedAt() {
        return featureCompletedAt;
    }

    public void refreshSourceManifest(int availableFileCount) {
        if (availableFileCount < 0 || availableFileCount > expectedFileCount) {
            throw new IllegalArgumentException("availableFileCount is outside the expected file count.");
        }
        this.availableFileCount = availableFileCount;
        if (status == HistoricalMonthRecoveryStatus.COMPLETED || ingestionCompletedAt != null) return;
        if (availableFileCount == expectedFileCount) {
            status = HistoricalMonthRecoveryStatus.PENDING;
            errorMessage = null;
        } else {
            status = HistoricalMonthRecoveryStatus.SOURCE_INCOMPLETE;
            errorMessage = "Expected monthly source files are incomplete. expected=" + expectedFileCount
                + ", available=" + availableFileCount;
        }
    }

    public boolean claim(String executionToken, Instant claimedAt, Instant leaseUntil) {
        if (status == HistoricalMonthRecoveryStatus.COMPLETED
            || status == HistoricalMonthRecoveryStatus.SOURCE_INCOMPLETE) return false;
        if (pipelineExecutionToken != null && pipelineLeaseUntil != null && pipelineLeaseUntil.isAfter(claimedAt)) {
            return false;
        }
        if (executionToken == null || executionToken.isBlank() || !leaseUntil.isAfter(claimedAt)) {
            throw new IllegalArgumentException("A valid execution token and lease are required.");
        }
        pipelineExecutionToken = executionToken;
        pipelineLeaseUntil = leaseUntil;
        pipelineAttemptCount++;
        status = nextIncompleteStage();
        return status != HistoricalMonthRecoveryStatus.COMPLETED;
    }

    public void completeIngestion(
        String executionToken,
        int importedFileCount,
        int failedFileCount,
        long sourceCandleRowCount,
        Instant completedAt,
        Instant nextLeaseUntil
    ) {
        requireOwnedStage(executionToken, HistoricalMonthRecoveryStatus.INGESTING);
        if (importedFileCount != expectedFileCount || failedFileCount != 0 || sourceCandleRowCount < 0) {
            throw new IllegalStateException("Every expected monthly source file must be imported before aggregation.");
        }
        this.importedFileCount = importedFileCount;
        this.failedFileCount = failedFileCount;
        this.sourceCandleRowCount = sourceCandleRowCount;
        ingestionCompletedAt = completedAt;
        status = HistoricalMonthRecoveryStatus.AGGREGATING;
        pipelineLeaseUntil = nextLeaseUntil;
        clearFailure();
    }

    public void completeAggregation(
        String executionToken,
        int aggregatedRowCount,
        Instant completedAt,
        Instant nextLeaseUntil
    ) {
        requireOwnedStage(executionToken, HistoricalMonthRecoveryStatus.AGGREGATING);
        if (aggregatedRowCount < 0) throw new IllegalArgumentException("aggregatedRowCount must not be negative.");
        this.aggregatedRowCount = aggregatedRowCount;
        aggregationCompletedAt = completedAt;
        status = HistoricalMonthRecoveryStatus.GENERATING_FEATURES;
        pipelineLeaseUntil = nextLeaseUntil;
        clearFailure();
    }

    public void completeFeatures(
        String executionToken,
        long generatedFeatureCount,
        long affectedFeatureCount,
        long skippedFeatureCount,
        Instant completedAt
    ) {
        requireOwnedStage(executionToken, HistoricalMonthRecoveryStatus.GENERATING_FEATURES);
        if (generatedFeatureCount < 0 || affectedFeatureCount < 0 || skippedFeatureCount < 0) {
            throw new IllegalArgumentException("Feature result counts must not be negative.");
        }
        this.generatedFeatureCount = generatedFeatureCount;
        this.affectedFeatureCount = affectedFeatureCount;
        this.skippedFeatureCount = skippedFeatureCount;
        featureCompletedAt = completedAt;
        this.completedAt = completedAt;
        status = HistoricalMonthRecoveryStatus.COMPLETED;
        clearFailure();
        releaseLease();
    }

    public void fail(String executionToken, String message, Instant failedAt) {
        requireExecutionToken(executionToken);
        failureStage = status.name();
        status = HistoricalMonthRecoveryStatus.FAILED;
        errorMessage = message;
        this.failedAt = failedAt;
        releaseLease();
    }

    private HistoricalMonthRecoveryStatus nextIncompleteStage() {
        if (ingestionCompletedAt == null) return HistoricalMonthRecoveryStatus.INGESTING;
        if (aggregationCompletedAt == null) return HistoricalMonthRecoveryStatus.AGGREGATING;
        if (featureCompletedAt == null) return HistoricalMonthRecoveryStatus.GENERATING_FEATURES;
        return HistoricalMonthRecoveryStatus.COMPLETED;
    }

    private void requireOwnedStage(String executionToken, HistoricalMonthRecoveryStatus expectedStatus) {
        requireExecutionToken(executionToken);
        if (status != expectedStatus) {
            throw new IllegalStateException("Recovery task stage does not match. expected=" + expectedStatus
                + ", actual=" + status);
        }
    }

    private void requireExecutionToken(String executionToken) {
        if (pipelineExecutionToken == null || !pipelineExecutionToken.equals(executionToken)) {
            throw new IllegalStateException("Historical recovery task is not owned by the execution token.");
        }
    }

    private void clearFailure() {
        failureStage = null;
        errorMessage = null;
        failedAt = null;
    }

    private void releaseLease() {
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
