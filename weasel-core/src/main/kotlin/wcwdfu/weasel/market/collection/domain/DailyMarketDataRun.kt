package wcwdfu.weasel.market.collection.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint
import jakarta.persistence.Version

import jakarta.persistence.*
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

@Entity
@Table(
    name = "daily_market_data_run",
    uniqueConstraints = [UniqueConstraint(
        name = "uk_daily_market_data_run_target_scope",
        columnNames = ["target_day", "scope_key"]
    )]
)
class DailyMarketDataRun {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @Column(name = "target_day", nullable = false)
    var targetDay: LocalDate? = null
        protected set

    @Column(name = "scope_key", nullable = false, length = 200)
    var scopeKey: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    var status: DailyMarketDataRunStatus? = null
        protected set

    @Column(name = "source_delay_warning_attempts", nullable = false)
    var sourceDelayWarningAttempts: Int = 0
        protected set

    @Column(name = "source_stale_attempts", nullable = false)
    var sourceStaleAttempts: Int = 0
        protected set

    @Column(name = "pipeline_failure_limit", nullable = false)
    var pipelineFailureLimit: Int = 0
        protected set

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

    @Column(name = "first_source_checked_at")
    var firstSourceCheckedAt: Instant? = null
        protected set

    @Column(name = "last_source_checked_at")
    var lastSourceCheckedAt: Instant? = null
        protected set

    @Column(name = "source_ready_at")
    var sourceReadyAt: Instant? = null
        protected set

    @Column(name = "source_publication_started_at")
    var sourcePublicationStartedAt: Instant? = null
        protected set

    @Column(name = "next_source_check_at")
    var nextSourceCheckAt: Instant? = null
        protected set

    @Column(name = "error_message", columnDefinition = "text")
    var errorMessage: String? = null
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
        targetDay: LocalDate?,
        scopeKey: String?,
        sourceDelayWarningAttempts: Int,
        sourceStaleAttempts: Int,
        pipelineFailureLimit: Int,
        expectedFileCount: Int
    ) {
        require(sourceDelayWarningAttempts >= 1) { "sourceDelayWarningAttempts must be greater than zero." }
        require(sourceStaleAttempts > sourceDelayWarningAttempts) { "sourceStaleAttempts must be greater than sourceDelayWarningAttempts." }
        require(pipelineFailureLimit >= 1) { "pipelineFailureLimit must be greater than zero." }
        require(expectedFileCount >= 1) { "expectedFileCount must be greater than zero." }
        this.targetDay = targetDay
        this.scopeKey = scopeKey
        this.status = DailyMarketDataRunStatus.PREPARING
        this.sourceDelayWarningAttempts = sourceDelayWarningAttempts
        this.sourceStaleAttempts = sourceStaleAttempts
        this.pipelineFailureLimit = pipelineFailureLimit
        this.expectedFileCount = expectedFileCount
        this.missingFileCount = expectedFileCount
    }

    val featureRowCount: Long
        get() = generatedFeatureCount + skippedFeatureCount

    val totalProcessedRowCount: Long
        get() = sourceCandleRowCount + aggregatedRowCount + this.featureRowCount

    fun canCheckSource(now: Instant): Boolean {
        return status != DailyMarketDataRunStatus.COMPLETED && status != DailyMarketDataRunStatus.STALE && status != DailyMarketDataRunStatus.RETRY_EXHAUSTED && (missingFileCount > 0 || checkErrorFileCount > 0)
                && (nextSourceCheckAt == null || !nextSourceCheckAt!!.isAfter(now))
    }

    fun recordSourceCheck(
        readyFileCount: Int,
        publicationDetected: Boolean,
        checkedAt: Instant,
        retryInterval: Duration
    ) {
        recordSourceCheck(
            readyFileCount,
            expectedFileCount - readyFileCount,
            0,
            publicationDetected,
            checkedAt,
            retryInterval
        )
    }

    fun recordSourceCheck(
        readyFileCount: Int,
        missingFileCount: Int,
        checkErrorFileCount: Int,
        publicationDetected: Boolean,
        checkedAt: Instant,
        retryInterval: Duration
    ) {
        validateSourceFileCounts(readyFileCount, missingFileCount, checkErrorFileCount)
        require(!(retryInterval.isZero() || retryInterval.isNegative())) { "retryInterval must be greater than zero." }
        this.readyFileCount = readyFileCount
        this.missingFileCount = missingFileCount
        this.checkErrorFileCount = checkErrorFileCount
        if (firstSourceCheckedAt == null) firstSourceCheckedAt = checkedAt
        lastSourceCheckedAt = checkedAt
        errorMessage = null
        if (publicationDetected && sourcePublicationStartedAt == null) sourcePublicationStartedAt = checkedAt

        if (sourcePublicationStartedAt == null) {
            status = DailyMarketDataRunStatus.WAITING_SOURCE
            nextSourceCheckAt = checkedAt.plus(retryInterval)
            return
        }

        if (missingFileCount == 0 && checkErrorFileCount > 0) {
            status = DailyMarketDataRunStatus.WAITING_SOURCE
            errorMessage = "One or more Binance daily source checks failed and will be retried."
            nextSourceCheckAt = checkedAt.plus(retryInterval)
            return
        }

        sourceCheckAttemptCount++

        if (missingFileCount == 0 && checkErrorFileCount == 0) {
            status = DailyMarketDataRunStatus.READY
            sourceReadyAt = checkedAt
            nextSourceCheckAt = null
            return
        }
        if (sourceCheckAttemptCount >= sourceStaleAttempts) {
            status = DailyMarketDataRunStatus.STALE
            errorMessage =
                "Binance daily source publication remained incomplete through the configured stale threshold."
            nextSourceCheckAt = null
            return
        }
        if (sourceCheckAttemptCount >= sourceDelayWarningAttempts) {
            status = DailyMarketDataRunStatus.SOURCE_NOT_READY
            errorMessage = "Binance daily source publication is delayed beyond the configured warning threshold."
            nextSourceCheckAt = checkedAt.plus(retryInterval)
            return
        }
        status = DailyMarketDataRunStatus.WAITING_SOURCE
        nextSourceCheckAt = checkedAt.plus(retryInterval)
    }

    private fun validateSourceFileCounts(
        readyFileCount: Int,
        missingFileCount: Int,
        checkErrorFileCount: Int
    ) {
        require(!(readyFileCount < 0 || missingFileCount < 0 || checkErrorFileCount < 0 || readyFileCount + missingFileCount + checkErrorFileCount != expectedFileCount)) { "Source file counts must be non-negative and total expectedFileCount." }
    }

    fun summarizeSymbolRuns(
        summary: DailyMarketDataSymbolRunSummary,
        summarizedAt: Instant?
    ) {
        val symbolRunCount = summary.symbolRunCount
        val completedSymbolCount = summary.completedSymbolCount
        val staleSymbolCount = summary.staleSymbolCount
        val failedSymbolCount = summary.failedSymbolCount
        val retryExhaustedSymbolCount = summary.retryExhaustedSymbolCount
        val activeSymbolCount = summary.activeSymbolCount
        require(
            !(symbolRunCount < 1 || completedSymbolCount < 0 || staleSymbolCount < 0 || failedSymbolCount < 0 || retryExhaustedSymbolCount < 0 || activeSymbolCount < 0 || (completedSymbolCount + staleSymbolCount + failedSymbolCount
                    + retryExhaustedSymbolCount + activeSymbolCount) > symbolRunCount)
        ) { "Invalid daily symbol run summary counts." }
        this.importedFileCount = summary.importedFileCount
        this.failedFileCount = summary.failedFileCount
        this.sourceCandleRowCount = summary.sourceCandleRowCount
        this.aggregatedRowCount = summary.aggregatedRowCount
        this.generatedFeatureCount = summary.generatedFeatureCount
        this.affectedFeatureCount = summary.affectedFeatureCount
        this.skippedFeatureCount = summary.skippedFeatureCount
        if (completedSymbolCount == symbolRunCount) {
            status = DailyMarketDataRunStatus.COMPLETED
            completedAt = summarizedAt
            failedAt = null
            failureStage = null
            errorMessage = null
            return
        }
        if (failedSymbolCount > 0) {
            status = DailyMarketDataRunStatus.FAILED
            failedAt = summarizedAt
            failureStage = "SYMBOL_PIPELINE"
            errorMessage = failedSymbolCount.toString() + " symbol pipeline(s) failed."
            return
        }
        if (completedSymbolCount + staleSymbolCount + retryExhaustedSymbolCount == symbolRunCount
            && retryExhaustedSymbolCount > 0
        ) {
            status = DailyMarketDataRunStatus.RETRY_EXHAUSTED
            failedAt = summarizedAt
            failureStage = "SYMBOL_PIPELINE"
            errorMessage = retryExhaustedSymbolCount.toString() + " symbol pipeline(s) exhausted automatic retries."
            return
        }
        if (completedSymbolCount + staleSymbolCount == symbolRunCount) {
            status = DailyMarketDataRunStatus.STALE
            failedAt = null
            failureStage = null
            errorMessage = staleSymbolCount.toString() + " symbol source group(s) reached the stale threshold."
            return
        }
        failedAt = null
        failureStage = null
        if (missingFileCount == 0 && checkErrorFileCount == 0 && activeSymbolCount > 0) {
            status = DailyMarketDataRunStatus.READY
            errorMessage = null
        } else if (missingFileCount == 0 && checkErrorFileCount > 0) {
            status = DailyMarketDataRunStatus.WAITING_SOURCE
            errorMessage = "One or more Binance daily source checks failed and will be retried."
        } else if (sourceCheckAttemptCount >= sourceDelayWarningAttempts) {
            status = DailyMarketDataRunStatus.SOURCE_NOT_READY
            errorMessage = "One or more symbol source groups are delayed beyond the warning threshold."
        } else {
            status = DailyMarketDataRunStatus.WAITING_SOURCE
            errorMessage = null
        }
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
