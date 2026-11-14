package wcwdfu.weasel.market.recovery.domain

import wcwdfu.weasel.common.text.isJavaBlank

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import jakarta.persistence.Version

import jakarta.persistence.*
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth

@Entity
@Table(
    name = "historical_month_recovery_task",
    uniqueConstraints = [UniqueConstraint(
        name = "uk_historical_month_recovery_task_target",
        columnNames = ["market_symbol_id", "target_month"]
    )]
)
class HistoricalMonthRecoveryTask {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    var marketSymbol: MarketSymbol? = null
        protected set

    @Column(name = "target_month", nullable = false)
    private var targetMonth: LocalDate? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private var status: HistoricalMonthRecoveryStatus? = null

    @Column(name = "expected_file_count", nullable = false)
    var expectedFileCount: Int = 0
        protected set

    @Column(name = "available_file_count", nullable = false)
    var availableFileCount: Int = 0
        protected set

    @Column(name = "imported_file_count", nullable = false)
    var importedFileCount: Int = 0
        protected set

    @Column(name = "failed_file_count", nullable = false)
    var failedFileCount: Int = 0
        protected set

    @Column(name = "source_candle_row_count", nullable = false)
    var sourceCandleRowCount: Long = 0
        protected set

    @Column(name = "aggregated_row_count", nullable = false)
    var aggregatedRowCount: Int = 0
        protected set

    @Column(name = "generated_feature_count", nullable = false)
    var generatedFeatureCount: Long = 0
        protected set

    @Column(name = "affected_feature_count", nullable = false)
    var affectedFeatureCount: Long = 0
        protected set

    @Column(name = "skipped_feature_count", nullable = false)
    var skippedFeatureCount: Long = 0
        protected set

    @Column(name = "pipeline_execution_token", length = 36)
    private var pipelineExecutionToken: String? = null

    @Column(name = "pipeline_lease_until")
    var pipelineLeaseUntil: Instant? = null
        protected set

    @Column(name = "pipeline_attempt_count", nullable = false)
    var pipelineAttemptCount: Int = 0
        protected set

    @Column(name = "ingestion_completed_at")
    var ingestionCompletedAt: Instant? = null
        protected set

    @Column(name = "aggregation_completed_at")
    var aggregationCompletedAt: Instant? = null
        protected set

    @Column(name = "feature_completed_at")
    var featureCompletedAt: Instant? = null
        protected set

    @Column(name = "completed_at")
    private var completedAt: Instant? = null

    @Column(name = "failed_at")
    private var failedAt: Instant? = null

    @Column(name = "failure_stage", length = 40)
    private var failureStage: String? = null

    @Column(name = "error_message", columnDefinition = "text")
    var errorMessage: String? = null
        protected set

    @Version
    @Column(nullable = false)
    private var version: Long = 0

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(marketSymbol: MarketSymbol?, targetMonth: YearMonth, expectedFileCount: Int) {
        require(expectedFileCount >= 1) { "expectedFileCount must be greater than zero." }
        this.marketSymbol = marketSymbol
        this.targetMonth = targetMonth.atDay(1)
        this.expectedFileCount = expectedFileCount
        this.status = HistoricalMonthRecoveryStatus.SOURCE_INCOMPLETE
    }

    fun getTargetMonth(): YearMonth { return YearMonth.from(targetMonth) }

    fun getStatus(): HistoricalMonthRecoveryStatus { return status!! }

    fun refreshSourceManifest(availableFileCount: Int) {
        require(!(availableFileCount < 0 || availableFileCount > expectedFileCount)) { "availableFileCount is outside the expected file count." }
        this.availableFileCount = availableFileCount
        if (status == HistoricalMonthRecoveryStatus.COMPLETED || ingestionCompletedAt != null) return
        if (availableFileCount == expectedFileCount) {
            status = HistoricalMonthRecoveryStatus.PENDING
            errorMessage = null
        } else {
            status = HistoricalMonthRecoveryStatus.SOURCE_INCOMPLETE
            errorMessage = ("Expected monthly source files are incomplete. expected=" + expectedFileCount
                    + ", available=" + availableFileCount)
        }
    }

    fun claim(executionToken: String, claimedAt: Instant, leaseUntil: Instant): Boolean {
        if (status == HistoricalMonthRecoveryStatus.COMPLETED
            || status == HistoricalMonthRecoveryStatus.SOURCE_INCOMPLETE
        ) return false
        if (pipelineExecutionToken != null && pipelineLeaseUntil != null && pipelineLeaseUntil!!.isAfter(claimedAt)) {
            return false
        }
        require(!(executionToken == null || executionToken.isJavaBlank() || !leaseUntil.isAfter(claimedAt))) { "A valid execution token and lease are required." }
        pipelineExecutionToken = executionToken
        pipelineLeaseUntil = leaseUntil
        pipelineAttemptCount++
        status = nextIncompleteStage()
        return status != HistoricalMonthRecoveryStatus.COMPLETED
    }

    fun completeIngestion(
        executionToken: String?,
        importedFileCount: Int,
        failedFileCount: Int,
        sourceCandleRowCount: Long,
        completedAt: Instant?,
        nextLeaseUntil: Instant?
    ) {
        requireOwnedStage(executionToken, HistoricalMonthRecoveryStatus.INGESTING)
        check(!(importedFileCount != expectedFileCount || failedFileCount != 0 || sourceCandleRowCount < 0)) { "Every expected monthly source file must be imported before aggregation." }
        this.importedFileCount = importedFileCount
        this.failedFileCount = failedFileCount
        this.sourceCandleRowCount = sourceCandleRowCount
        ingestionCompletedAt = completedAt
        status = HistoricalMonthRecoveryStatus.AGGREGATING
        pipelineLeaseUntil = nextLeaseUntil
        clearFailure()
    }

    fun completeAggregation(
        executionToken: String?,
        aggregatedRowCount: Int,
        completedAt: Instant?,
        nextLeaseUntil: Instant?
    ) {
        requireOwnedStage(executionToken, HistoricalMonthRecoveryStatus.AGGREGATING)
        require(aggregatedRowCount >= 0) { "aggregatedRowCount must not be negative." }
        this.aggregatedRowCount = aggregatedRowCount
        aggregationCompletedAt = completedAt
        status = HistoricalMonthRecoveryStatus.GENERATING_FEATURES
        pipelineLeaseUntil = nextLeaseUntil
        clearFailure()
    }

    fun completeFeatures(
        executionToken: String?,
        generatedFeatureCount: Long,
        affectedFeatureCount: Long,
        skippedFeatureCount: Long,
        completedAt: Instant?
    ) {
        requireOwnedStage(executionToken, HistoricalMonthRecoveryStatus.GENERATING_FEATURES)
        require(!(generatedFeatureCount < 0 || affectedFeatureCount < 0 || skippedFeatureCount < 0)) { "Feature result counts must not be negative." }
        this.generatedFeatureCount = generatedFeatureCount
        this.affectedFeatureCount = affectedFeatureCount
        this.skippedFeatureCount = skippedFeatureCount
        featureCompletedAt = completedAt
        this.completedAt = completedAt
        status = HistoricalMonthRecoveryStatus.COMPLETED
        clearFailure()
        releaseLease()
    }

    fun fail(executionToken: String?, message: String?, failedAt: Instant?) {
        requireExecutionToken(executionToken)
        failureStage = status!!.name
        status = HistoricalMonthRecoveryStatus.FAILED
        errorMessage = message
        this.failedAt = failedAt
        releaseLease()
    }

    private fun nextIncompleteStage(): HistoricalMonthRecoveryStatus {
        if (ingestionCompletedAt == null) return HistoricalMonthRecoveryStatus.INGESTING
        if (aggregationCompletedAt == null) return HistoricalMonthRecoveryStatus.AGGREGATING
        if (featureCompletedAt == null) return HistoricalMonthRecoveryStatus.GENERATING_FEATURES
        return HistoricalMonthRecoveryStatus.COMPLETED
    }

    private fun requireOwnedStage(executionToken: String?, expectedStatus: HistoricalMonthRecoveryStatus?) {
        requireExecutionToken(executionToken)
        check(status == expectedStatus) {
            ("Recovery task stage does not match. expected=" + expectedStatus
                    + ", actual=" + status)
        }
    }

    private fun requireExecutionToken(executionToken: String?) {
        check(!(pipelineExecutionToken == null || pipelineExecutionToken != executionToken)) { "Historical recovery task is not owned by the execution token." }
    }

    private fun clearFailure() {
        failureStage = null
        errorMessage = null
        failedAt = null
    }

    private fun releaseLease() {
        pipelineExecutionToken = null
        pipelineLeaseUntil = null
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        createdAt = now
        updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { updatedAt = Instant.now() }
}
