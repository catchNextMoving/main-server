package wcwdfu.weasel.market.collection.domain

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

@Entity
@Table(
    name = "daily_market_data_symbol_run",
    uniqueConstraints = [UniqueConstraint(
        name = "uk_daily_market_data_symbol_run_target",
        columnNames = ["daily_run_id", "market_symbol_id"]
    )]
)
class DailyMarketDataSymbolRun {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "daily_run_id", nullable = false)
    private var dailyRun: DailyMarketDataRun? = null

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    var marketSymbol: MarketSymbol? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private var status: DailyMarketDataRunStatus? = null

    @Column(name = "source_check_attempt_count", nullable = false)
    var sourceCheckAttemptCount: Int = 0
        protected set

    @Column(name = "expected_file_count", nullable = false)
    var expectedFileCount: Int = 0
        protected set

    @Column(name = "ready_file_count", nullable = false)
    var readyFileCount: Int = 0
        protected set

    @Column(name = "missing_file_count", nullable = false)
    var missingFileCount: Int = 0
        protected set

    @Column(name = "check_error_file_count", nullable = false)
    var checkErrorFileCount: Int = 0
        protected set

    @Column(name = "last_source_checked_at")
    var lastSourceCheckedAt: Instant? = null
        protected set

    @Column(name = "source_ready_at")
    var sourceReadyAt: Instant? = null
        protected set

    @Column(name = "next_source_check_at")
    var nextSourceCheckAt: Instant? = null
        protected set

    @Column(name = "error_message", columnDefinition = "text")
    var errorMessage: String? = null
        protected set

    @Column(name = "pipeline_execution_token", length = 36)
    var pipelineExecutionToken: String? = null
        protected set

    @Column(name = "pipeline_lease_until")
    var pipelineLeaseUntil: Instant? = null
        protected set

    @Column(name = "pipeline_attempt_count", nullable = false)
    var pipelineAttemptCount: Int = 0
        protected set

    @Column(name = "ingestion_started_at")
    var ingestionStartedAt: Instant? = null
        protected set

    @Column(name = "ingestion_completed_at")
    var ingestionCompletedAt: Instant? = null
        protected set

    @Column(name = "aggregation_started_at")
    var aggregationStartedAt: Instant? = null
        protected set

    @Column(name = "aggregation_completed_at")
    var aggregationCompletedAt: Instant? = null
        protected set

    @Column(name = "feature_started_at")
    var featureStartedAt: Instant? = null
        protected set

    @Column(name = "feature_completed_at")
    var featureCompletedAt: Instant? = null
        protected set

    @Column(name = "feature_preparation_duration_ms")
    var featurePreparationDurationMs: Long? = null
        protected set

    @Column(name = "feature_queue_duration_ms")
    var featureQueueDurationMs: Long? = null
        protected set

    @Column(name = "feature_write_duration_ms")
    var featureWriteDurationMs: Long? = null
        protected set

    @Column(name = "completed_at")
    var completedAt: Instant? = null
        protected set

    @Column(name = "failed_at")
    var failedAt: Instant? = null
        protected set

    @Column(name = "failure_stage", length = 40)
    var failureStage: String? = null
        protected set

    @Column(name = "consecutive_pipeline_failure_count", nullable = false)
    var consecutivePipelineFailureCount: Int = 0
        protected set

    @Column(name = "retry_exhausted_at")
    var retryExhaustedAt: Instant? = null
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

    @Version
    @Column(nullable = false)
    private var version: Long = 0

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        protected set

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
        protected set

    protected constructor()

    constructor(
        dailyRun: DailyMarketDataRun,
        marketSymbol: MarketSymbol?,
        expectedFileCount: Int
    ) {
        require(expectedFileCount >= 1) { "expectedFileCount must be greater than zero." }
        this.dailyRun = dailyRun
        this.marketSymbol = marketSymbol
        this.status = DailyMarketDataRunStatus.PREPARING
        this.expectedFileCount = expectedFileCount
        this.missingFileCount = expectedFileCount
    }

    fun getDailyRun(): DailyMarketDataRun { return dailyRun!! }

    fun getStatus(): DailyMarketDataRunStatus { return status!! }

    val pipelineFailureLimit: Int
        get() = dailyRun!!.pipelineFailureLimit

    val featureRowCount: Long
        get() = generatedFeatureCount + skippedFeatureCount

    val totalProcessedRowCount: Long
        get() = sourceCandleRowCount + aggregatedRowCount + this.featureRowCount

    fun canCheckSource(now: Instant): Boolean {
        return (status == DailyMarketDataRunStatus.PREPARING || status == DailyMarketDataRunStatus.WAITING_SOURCE || status == DailyMarketDataRunStatus.SOURCE_NOT_READY)
                && (nextSourceCheckAt == null || !nextSourceCheckAt!!.isAfter(now))
    }

    fun recordSourceCheck(
        readyFileCount: Int,
        sourceAttemptCount: Int,
        publicationStarted: Boolean,
        warningAttempts: Int,
        staleAttempts: Int,
        checkedAt: Instant,
        nextCheckAt: Instant?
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
        )
    }

    fun recordSourceCheck(
        readyFileCount: Int,
        missingFileCount: Int,
        checkErrorFileCount: Int,
        sourceAttemptCount: Int,
        publicationStarted: Boolean,
        warningAttempts: Int,
        staleAttempts: Int,
        checkedAt: Instant,
        nextCheckAt: Instant?
    ) {
        if (!canCheckSource(checkedAt)) return
        require(!(readyFileCount < 0 || missingFileCount < 0 || checkErrorFileCount < 0 || readyFileCount + missingFileCount + checkErrorFileCount != expectedFileCount)) { "Source file counts must be non-negative and total expectedFileCount." }
        this.readyFileCount = readyFileCount
        this.missingFileCount = missingFileCount
        this.checkErrorFileCount = checkErrorFileCount
        lastSourceCheckedAt = checkedAt
        errorMessage = null

        if (!publicationStarted) {
            status = DailyMarketDataRunStatus.WAITING_SOURCE
            nextSourceCheckAt = nextCheckAt
            return
        }

        if (missingFileCount == 0 && checkErrorFileCount == 0) {
            sourceCheckAttemptCount = sourceAttemptCount
            status = DailyMarketDataRunStatus.READY
            sourceReadyAt = checkedAt
            nextSourceCheckAt = null
            return
        }
        if (missingFileCount == 0) {
            status = DailyMarketDataRunStatus.WAITING_SOURCE
            errorMessage = "One or more source file checks failed and will be retried."
            nextSourceCheckAt = nextCheckAt
            return
        }

        sourceCheckAttemptCount = sourceAttemptCount
        if (sourceCheckAttemptCount >= staleAttempts) {
            status = DailyMarketDataRunStatus.STALE
            errorMessage = "One or more symbol source files remained incomplete through the stale threshold."
            nextSourceCheckAt = null
            return
        }
        if (sourceCheckAttemptCount >= warningAttempts) {
            status = DailyMarketDataRunStatus.SOURCE_NOT_READY
            errorMessage = "One or more symbol source files are delayed beyond the warning threshold."
        } else {
            status = DailyMarketDataRunStatus.WAITING_SOURCE
        }
        nextSourceCheckAt = nextCheckAt
    }

    fun claimPipeline(executionToken: String, claimedAt: Instant, leaseUntil: Instant): Boolean {
        if (status == DailyMarketDataRunStatus.COMPLETED
            || status == DailyMarketDataRunStatus.RETRY_EXHAUSTED
        ) { return false }
        if (status != DailyMarketDataRunStatus.READY && status != DailyMarketDataRunStatus.INGESTING && status != DailyMarketDataRunStatus.AGGREGATING && status != DailyMarketDataRunStatus.GENERATING_FEATURES && status != DailyMarketDataRunStatus.FAILED) {
            return false
        }
        if (pipelineExecutionToken != null && pipelineLeaseUntil != null && pipelineLeaseUntil!!.isAfter(claimedAt)) {
            return false
        }
        require(
            !(executionToken == null || executionToken.isJavaBlank() || leaseUntil == null || !leaseUntil.isAfter(
                claimedAt
            ))
        ) { "A valid pipeline execution token and lease are required." }

        pipelineExecutionToken = executionToken
        pipelineLeaseUntil = leaseUntil
        pipelineAttemptCount++
        status = nextIncompleteStage()
        markStageStarted(status!!, claimedAt)
        return true
    }

    fun recordIngestionProgress(
        executionToken: String?,
        importedFileCount: Int,
        failedFileCount: Int,
        sourceCandleRowCount: Long
    ) {
        requireOwnedStage(executionToken, DailyMarketDataRunStatus.INGESTING)
        require(!(importedFileCount < 0 || failedFileCount < 0 || importedFileCount + failedFileCount > expectedFileCount)) { "Ingestion progress counts are outside the expected file count." }
        require(sourceCandleRowCount >= 0) { "sourceCandleRowCount must not be negative." }
        this.importedFileCount = importedFileCount
        this.failedFileCount = failedFileCount
        this.sourceCandleRowCount = sourceCandleRowCount
    }

    fun completeIngestion(
        executionToken: String?,
        importedFileCount: Int,
        failedFileCount: Int,
        sourceCandleRowCount: Long,
        completedAt: Instant?,
        nextLeaseUntil: Instant?
    ) {
        requireOwnedStage(executionToken, DailyMarketDataRunStatus.INGESTING)
        check(!(importedFileCount != expectedFileCount || failedFileCount != 0)) { "Every expected symbol file must be imported before aggregation." }
        this.importedFileCount = importedFileCount
        this.failedFileCount = failedFileCount
        require(sourceCandleRowCount >= 0) { "sourceCandleRowCount must not be negative." }
        this.sourceCandleRowCount = sourceCandleRowCount
        ingestionCompletedAt = completedAt
        clearPipelineFailure()
        status = DailyMarketDataRunStatus.AGGREGATING
        aggregationStartedAt = completedAt
        pipelineLeaseUntil = nextLeaseUntil
    }

    fun completeAggregation(
        executionToken: String?,
        aggregatedRowCount: Int,
        completedAt: Instant?,
        nextLeaseUntil: Instant?
    ) {
        requireOwnedStage(executionToken, DailyMarketDataRunStatus.AGGREGATING)
        require(aggregatedRowCount >= 0) { "aggregatedRowCount must not be negative." }
        this.aggregatedRowCount = aggregatedRowCount
        aggregationCompletedAt = completedAt
        clearPipelineFailure()
        status = DailyMarketDataRunStatus.GENERATING_FEATURES
        featureStartedAt = completedAt
        pipelineLeaseUntil = nextLeaseUntil
    }

    @kotlin.jvm.JvmOverloads
    fun completeFeatures(
        executionToken: String?, generatedFeatureCount: Long, affectedFeatureCount: Long,
        skippedFeatureCount: Long, completedAt: Instant?, durations: FeatureStageDurations? = null
    ) {
        requireOwnedStage(executionToken, DailyMarketDataRunStatus.GENERATING_FEATURES)
        require(!(generatedFeatureCount < 0 || affectedFeatureCount < 0 || skippedFeatureCount < 0)) { "Feature result counts must not be negative." }
        this.generatedFeatureCount = generatedFeatureCount
        this.affectedFeatureCount = affectedFeatureCount
        this.skippedFeatureCount = skippedFeatureCount
        featurePreparationDurationMs = if (durations == null) null else durations.preparationMs
        featureQueueDurationMs = if (durations == null) null else durations.queueMs
        featureWriteDurationMs = if (durations == null) null else durations.writeMs
        featureCompletedAt = completedAt
        this.completedAt = completedAt
        clearPipelineFailure()
        status = DailyMarketDataRunStatus.COMPLETED
        releasePipelineLease()
    }

    fun failPipeline(executionToken: String?, message: String?, failedAt: Instant?) {
        requireExecutionToken(executionToken)
        val failedStage = status!!.name
        consecutivePipelineFailureCount = if (failedStage == failureStage)
            consecutivePipelineFailureCount + 1
        else
            1
        failureStage = failedStage
        if (consecutivePipelineFailureCount >= dailyRun!!.pipelineFailureLimit) {
            status = DailyMarketDataRunStatus.RETRY_EXHAUSTED
            retryExhaustedAt = failedAt
        } else {
            status = DailyMarketDataRunStatus.FAILED
            retryExhaustedAt = null
        }
        errorMessage = message
        this.failedAt = failedAt
        releasePipelineLease()
    }

    private fun clearPipelineFailure() {
        consecutivePipelineFailureCount = 0
        failureStage = null
        errorMessage = null
        failedAt = null
        retryExhaustedAt = null
    }

    private fun nextIncompleteStage(): DailyMarketDataRunStatus {
        if (ingestionCompletedAt == null) return DailyMarketDataRunStatus.INGESTING
        if (aggregationCompletedAt == null) return DailyMarketDataRunStatus.AGGREGATING
        if (featureCompletedAt == null) return DailyMarketDataRunStatus.GENERATING_FEATURES
        return DailyMarketDataRunStatus.COMPLETED
    }

    private fun markStageStarted(stage: DailyMarketDataRunStatus, startedAt: Instant?) {
        when (stage) {
            DailyMarketDataRunStatus.INGESTING -> ingestionStartedAt = startedAt
            DailyMarketDataRunStatus.AGGREGATING -> aggregationStartedAt = startedAt
            DailyMarketDataRunStatus.GENERATING_FEATURES -> featureStartedAt = startedAt
            else -> {}
        }
    }

    private fun requireOwnedStage(executionToken: String?, expectedStatus: DailyMarketDataRunStatus?) {
        requireExecutionToken(executionToken)
        check(status == expectedStatus) { "Symbol pipeline stage mismatch. expected=" + expectedStatus + ", actual=" + status }
    }

    private fun requireExecutionToken(executionToken: String?) {
        check(!(pipelineExecutionToken == null || pipelineExecutionToken != executionToken)) { "Symbol pipeline execution token does not own this run." }
    }

    private fun releasePipelineLease() {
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
