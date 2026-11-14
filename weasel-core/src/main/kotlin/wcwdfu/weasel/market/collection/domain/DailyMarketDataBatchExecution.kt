package wcwdfu.weasel.market.collection.domain

import wcwdfu.weasel.common.text.isJavaBlank

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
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
    name = "daily_market_data_batch_execution",
    uniqueConstraints = [UniqueConstraint(
        name = "uk_daily_market_data_batch_execution_spring_id",
        columnNames = ["spring_batch_execution_id"]
    )]
)
class DailyMarketDataBatchExecution {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @Column(name = "spring_batch_execution_id", nullable = false)
    var springBatchExecutionId: Long? = null
        protected set

    @Column(name = "scope_key", nullable = false, length = 200)
    var scopeKey: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, length = 20)
    var triggerType: DailyMarketDataBatchTriggerType? = null
        protected set

    @ManyToOne
    @JoinColumn(name = "manual_request_id")
    var manualRequest: DailyMarketDataManualRequest? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: DailyMarketDataBatchExecutionStatus? = null
        protected set

    @Column(name = "started_at", nullable = false)
    private var startedAt: Instant? = null

    @Column(name = "completed_at")
    var completedAt: Instant? = null
        protected set

    @Column(name = "duration_ms")
    var durationMs: Long? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "current_stage", length = 40)
    var currentStage: DailyMarketDataBatchExecutionStage? = null
        protected set

    @Column(name = "current_target_day")
    var currentTargetDay: LocalDate? = null
        protected set

    @Column(name = "planned_target_count", nullable = false)
    var plannedTargetCount: Int = 0
        protected set

    @Column(name = "targets_planned_at")
    var targetsPlannedAt: Instant? = null
        protected set

    @Column(name = "completed_target_count", nullable = false)
    var completedTargetCount: Int = 0
        protected set

    @Column(name = "heartbeat_at", nullable = false)
    var lastActivityAt: Instant? = null
        protected set

    @Column(name = "lease_until", nullable = false)
    var visibleUntil: Instant? = null
        protected set

    protected constructor()

    constructor(springBatchExecutionId: Long, scopeKey: String, startedAt: Instant) : this(
        springBatchExecutionId,
        scopeKey,
        DailyMarketDataBatchTriggerType.AUTOMATIC,
        null,
        startedAt
    )

    constructor(
        springBatchExecutionId: Long,
        scopeKey: String,
        triggerType: DailyMarketDataBatchTriggerType,
        manualRequest: DailyMarketDataManualRequest?,
        startedAt: Instant
    ) {
        require(!(springBatchExecutionId == null || springBatchExecutionId < 1)) { "springBatchExecutionId must be positive." }
        require(!(scopeKey == null || scopeKey.isJavaBlank())) { "scopeKey must not be blank." }
        requireNotNull(triggerType) { "triggerType must not be null." }
        require((triggerType == DailyMarketDataBatchTriggerType.MANUAL) == (manualRequest != null)) { "Manual trigger and manual request must be provided together." }
        requireNotNull(startedAt) { "startedAt must not be null." }
        this.springBatchExecutionId = springBatchExecutionId
        this.scopeKey = scopeKey
        this.triggerType = triggerType
        this.manualRequest = manualRequest
        this.status = DailyMarketDataBatchExecutionStatus.STARTED
        this.startedAt = startedAt
        this.currentStage = DailyMarketDataBatchExecutionStage.PREPARING
    }

    fun getStartedAt(): Instant { return startedAt!! }

    fun refreshCurrentVisibility(activityAt: Instant, visibilityTtl: Duration) {
        require(!(activityAt == null || visibilityTtl == null || visibilityTtl.isNegative() || visibilityTtl.isZero())) { "A positive current-execution visibility TTL is required." }
        this.lastActivityAt = activityAt
        this.visibleUntil = activityAt.plus(visibilityTtl)
    }

    fun planTargets(plannedTargetCount: Int, plannedAt: Instant) {
        require(plannedTargetCount >= 0) { "plannedTargetCount must not be negative." }
        require(!(plannedAt == null || plannedAt.isBefore(startedAt))) { "plannedAt must not be before execution start." }
        check(targetsPlannedAt == null) { "Execution targets are already planned." }
        this.plannedTargetCount = plannedTargetCount
        this.targetsPlannedAt = plannedAt
    }

    fun startTarget(targetDay: LocalDate?) {
        this.currentTargetDay = targetDay
        this.currentStage = DailyMarketDataBatchExecutionStage.PROCESSING_TARGET
    }

    fun completeTarget() {
        if (completedTargetCount < plannedTargetCount) completedTargetCount++
        this.currentTargetDay = null
        this.currentStage = if (completedTargetCount < plannedTargetCount)
            DailyMarketDataBatchExecutionStage.COORDINATING
        else
            DailyMarketDataBatchExecutionStage.FINALIZING
    }

    fun complete(status: DailyMarketDataBatchExecutionStatus, completedAt: Instant) {
        requireNotNull(status) { "status must not be null." }
        require(!(completedAt == null || completedAt.isBefore(startedAt))) { "completedAt must not be before startedAt." }
        this.status = status
        this.completedAt = completedAt
        this.durationMs = Duration.between(startedAt, completedAt).toMillis()
        this.currentStage = null
        this.currentTargetDay = null
        this.lastActivityAt = completedAt
        this.visibleUntil = completedAt
    }

    fun markOrphaned(detectedAt: Instant) {
        if (!this.active) return
        complete(DailyMarketDataBatchExecutionStatus.FAILED, detectedAt)
    }

    val active: Boolean
        get() = status == DailyMarketDataBatchExecutionStatus.STARTING || status == DailyMarketDataBatchExecutionStatus.STARTED || status == DailyMarketDataBatchExecutionStatus.STOPPING
}
