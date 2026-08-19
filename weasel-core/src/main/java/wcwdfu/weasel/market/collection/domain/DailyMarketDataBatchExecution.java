package wcwdfu.weasel.market.collection.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Duration;
import java.time.Instant;

@Entity
@Table(
    name = "daily_market_data_batch_execution",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_daily_market_data_batch_execution_spring_id",
        columnNames = "spring_batch_execution_id"
    )
)
public class DailyMarketDataBatchExecution {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "spring_batch_execution_id", nullable = false)
    private Long springBatchExecutionId;

    @Column(name = "scope_key", nullable = false, length = 200)
    private String scopeKey;

    @Enumerated(EnumType.STRING)
    @Column(name = "trigger_type", nullable = false, length = 20)
    private DailyMarketDataBatchTriggerType triggerType;

    @ManyToOne
    @JoinColumn(name = "manual_request_id")
    private DailyMarketDataManualRequest manualRequest;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private DailyMarketDataBatchExecutionStatus status;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Enumerated(EnumType.STRING)
    @Column(name = "current_stage", length = 40)
    private DailyMarketDataBatchExecutionStage currentStage;

    @Column(name = "current_target_day")
    private java.time.LocalDate currentTargetDay;

    @Column(name = "planned_target_count", nullable = false)
    private int plannedTargetCount;

    @Column(name = "targets_planned_at")
    private Instant targetsPlannedAt;

    @Column(name = "completed_target_count", nullable = false)
    private int completedTargetCount;

    @Column(name = "heartbeat_at", nullable = false)
    private Instant lastActivityAt;

    @Column(name = "lease_until", nullable = false)
    private Instant visibleUntil;

    protected DailyMarketDataBatchExecution() {
    }

    public DailyMarketDataBatchExecution(Long springBatchExecutionId, String scopeKey, Instant startedAt) {
        this(springBatchExecutionId, scopeKey, DailyMarketDataBatchTriggerType.AUTOMATIC, null, startedAt);
    }

    public DailyMarketDataBatchExecution(
        Long springBatchExecutionId,
        String scopeKey,
        DailyMarketDataBatchTriggerType triggerType,
        DailyMarketDataManualRequest manualRequest,
        Instant startedAt
    ) {
        if (springBatchExecutionId == null || springBatchExecutionId < 1) {
            throw new IllegalArgumentException("springBatchExecutionId must be positive.");
        }
        if (scopeKey == null || scopeKey.isBlank()) {
            throw new IllegalArgumentException("scopeKey must not be blank.");
        }
        if (triggerType == null) throw new IllegalArgumentException("triggerType must not be null.");
        if ((triggerType == DailyMarketDataBatchTriggerType.MANUAL) != (manualRequest != null)) {
            throw new IllegalArgumentException("Manual trigger and manual request must be provided together.");
        }
        if (startedAt == null) {
            throw new IllegalArgumentException("startedAt must not be null.");
        }
        this.springBatchExecutionId = springBatchExecutionId;
        this.scopeKey = scopeKey;
        this.triggerType = triggerType;
        this.manualRequest = manualRequest;
        this.status = DailyMarketDataBatchExecutionStatus.STARTED;
        this.startedAt = startedAt;
        this.currentStage = DailyMarketDataBatchExecutionStage.PREPARING;
    }

    public Long getId() {
        return id;
    }

    public Long getSpringBatchExecutionId() {
        return springBatchExecutionId;
    }

    public String getScopeKey() {
        return scopeKey;
    }

    public DailyMarketDataBatchTriggerType getTriggerType() { return triggerType; }

    public DailyMarketDataManualRequest getManualRequest() { return manualRequest; }

    public DailyMarketDataBatchExecutionStatus getStatus() {
        return status;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getCompletedAt() {
        return completedAt;
    }

    public Long getDurationMs() {
        return durationMs;
    }

    public DailyMarketDataBatchExecutionStage getCurrentStage() {
        return currentStage;
    }

    public java.time.LocalDate getCurrentTargetDay() {
        return currentTargetDay;
    }

    public int getPlannedTargetCount() {
        return plannedTargetCount;
    }

    public Instant getTargetsPlannedAt() {
        return targetsPlannedAt;
    }

    public int getCompletedTargetCount() {
        return completedTargetCount;
    }

    public Instant getLastActivityAt() {
        return lastActivityAt;
    }

    public Instant getVisibleUntil() {
        return visibleUntil;
    }

    public void refreshCurrentVisibility(Instant activityAt, Duration visibilityTtl) {
        if (activityAt == null || visibilityTtl == null || visibilityTtl.isNegative() || visibilityTtl.isZero()) {
            throw new IllegalArgumentException("A positive current-execution visibility TTL is required.");
        }
        this.lastActivityAt = activityAt;
        this.visibleUntil = activityAt.plus(visibilityTtl);
    }

    public void planTargets(int plannedTargetCount, Instant plannedAt) {
        if (plannedTargetCount < 0) throw new IllegalArgumentException("plannedTargetCount must not be negative.");
        if (plannedAt == null || plannedAt.isBefore(startedAt)) {
            throw new IllegalArgumentException("plannedAt must not be before execution start.");
        }
        if (targetsPlannedAt != null) throw new IllegalStateException("Execution targets are already planned.");
        this.plannedTargetCount = plannedTargetCount;
        this.targetsPlannedAt = plannedAt;
    }

    public void startTarget(java.time.LocalDate targetDay) {
        this.currentTargetDay = targetDay;
        this.currentStage = DailyMarketDataBatchExecutionStage.PROCESSING_TARGET;
    }

    public void completeTarget() {
        if (completedTargetCount < plannedTargetCount) completedTargetCount++;
        this.currentTargetDay = null;
        this.currentStage = completedTargetCount < plannedTargetCount
            ? DailyMarketDataBatchExecutionStage.COORDINATING
            : DailyMarketDataBatchExecutionStage.FINALIZING;
    }

    public void complete(DailyMarketDataBatchExecutionStatus status, Instant completedAt) {
        if (status == null) throw new IllegalArgumentException("status must not be null.");
        if (completedAt == null || completedAt.isBefore(startedAt)) {
            throw new IllegalArgumentException("completedAt must not be before startedAt.");
        }
        this.status = status;
        this.completedAt = completedAt;
        this.durationMs = Duration.between(startedAt, completedAt).toMillis();
        this.currentStage = null;
        this.currentTargetDay = null;
        this.lastActivityAt = completedAt;
        this.visibleUntil = completedAt;
    }

    public void markOrphaned(Instant detectedAt) {
        if (!isActive()) return;
        complete(DailyMarketDataBatchExecutionStatus.FAILED, detectedAt);
    }

    public boolean isActive() {
        return status == DailyMarketDataBatchExecutionStatus.STARTING
            || status == DailyMarketDataBatchExecutionStatus.STARTED
            || status == DailyMarketDataBatchExecutionStatus.STOPPING;
    }
}
