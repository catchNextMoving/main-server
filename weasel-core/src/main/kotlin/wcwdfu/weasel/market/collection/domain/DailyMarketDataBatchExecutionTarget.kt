package wcwdfu.weasel.market.collection.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint

import jakarta.persistence.*
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

@Entity
@Table(
    name = "daily_market_data_batch_execution_target",
    uniqueConstraints = [UniqueConstraint(
        name = "uk_daily_market_data_batch_execution_target",
        columnNames = ["batch_execution_id", "target_day"]
    )]
)
class DailyMarketDataBatchExecutionTarget {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_execution_id", nullable = false)
    private var batchExecution: DailyMarketDataBatchExecution? = null

    @Column(name = "target_day", nullable = false)
    private var targetDay: LocalDate? = null

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "daily_run_id")
    var dailyRun: DailyMarketDataRun? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "selection_reason", nullable = false, length = 20)
    var selectionReason: DailyMarketDataTargetSelectionReason? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    var status: DailyMarketDataBatchExecutionTargetStatus? = null
        protected set

    @Column(name = "started_at")
    private var startedAt: Instant? = null

    @Column(name = "completed_at")
    var completedAt: Instant? = null
        protected set

    @Column(name = "duration_ms")
    var durationMs: Long? = null
        protected set

    protected constructor()

    constructor(
        batchExecution: DailyMarketDataBatchExecution,
        targetDay: LocalDate,
        dailyRun: DailyMarketDataRun?,
        selectionReason: DailyMarketDataTargetSelectionReason
    ) {
        require(!(batchExecution == null || targetDay == null || selectionReason == null)) { "Execution, target day, and selection reason are required." }
        this.batchExecution = batchExecution
        this.targetDay = targetDay
        this.selectionReason = selectionReason
        this.status = DailyMarketDataBatchExecutionTargetStatus.PLANNED
        if (dailyRun != null) linkDailyRun(dailyRun)
    }

    fun getBatchExecution(): DailyMarketDataBatchExecution { return batchExecution!! }

    fun getTargetDay(): LocalDate { return targetDay!! }

    fun getStartedAt(): Instant? { return startedAt }

    fun start(startedAt: Instant) {
        requireNotNull(startedAt) { "startedAt must not be null." }
        this.startedAt = startedAt
        this.completedAt = null
        this.durationMs = null
        this.status = DailyMarketDataBatchExecutionTargetStatus.PROCESSING_TARGET
    }

    fun complete(
        dailyRun: DailyMarketDataRun?,
        status: DailyMarketDataBatchExecutionTargetStatus,
        completedAt: Instant
    ) {
        if (dailyRun != null) linkDailyRun(dailyRun)
        require(!(startedAt == null || completedAt == null || completedAt.isBefore(startedAt))) { "A valid target execution time range is required." }
        requireNotNull(status) { "status must not be null." }
        this.status = status
        this.completedAt = completedAt
        this.durationMs = Duration.between(startedAt, completedAt).toMillis()
    }

    fun failInterrupted(detectedAt: Instant) {
        check(status == DailyMarketDataBatchExecutionTargetStatus.PROCESSING_TARGET) { "Only a processing execution target can be interrupted." }
        require(!(startedAt == null || detectedAt == null || detectedAt.isBefore(startedAt))) { "A valid interruption time is required." }
        status = DailyMarketDataBatchExecutionTargetStatus.FAILED
        completedAt = detectedAt
        durationMs = Duration.between(startedAt, detectedAt).toMillis()
    }

    fun linkDailyRun(dailyRun: DailyMarketDataRun) {
        require(targetDay == dailyRun.targetDay) { "Daily run target day must match the execution target day." }
        require(batchExecution!!.scopeKey == dailyRun.scopeKey) {
            ("Daily run scope must match the execution scope. executionScope="
                    + batchExecution!!.scopeKey
                    + ", runScope=" + dailyRun.scopeKey)
        }
        this.dailyRun = dailyRun
    }
}
