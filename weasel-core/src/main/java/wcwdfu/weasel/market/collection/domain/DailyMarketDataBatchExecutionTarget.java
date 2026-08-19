package wcwdfu.weasel.market.collection.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(
    name = "daily_market_data_batch_execution_target",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_daily_market_data_batch_execution_target",
        columnNames = {"batch_execution_id", "target_day"}
    )
)
public class DailyMarketDataBatchExecutionTarget {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "batch_execution_id", nullable = false)
    private DailyMarketDataBatchExecution batchExecution;

    @Column(name = "target_day", nullable = false)
    private LocalDate targetDay;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "daily_run_id")
    private DailyMarketDataRun dailyRun;

    @Enumerated(EnumType.STRING)
    @Column(name = "selection_reason", nullable = false, length = 20)
    private DailyMarketDataTargetSelectionReason selectionReason;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    private DailyMarketDataBatchExecutionTargetStatus status;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "duration_ms")
    private Long durationMs;

    protected DailyMarketDataBatchExecutionTarget() {
    }

    public DailyMarketDataBatchExecutionTarget(
        DailyMarketDataBatchExecution batchExecution,
        LocalDate targetDay,
        DailyMarketDataRun dailyRun,
        DailyMarketDataTargetSelectionReason selectionReason
    ) {
        if (batchExecution == null || targetDay == null || selectionReason == null) {
            throw new IllegalArgumentException("Execution, target day, and selection reason are required.");
        }
        this.batchExecution = batchExecution;
        this.targetDay = targetDay;
        this.selectionReason = selectionReason;
        this.status = DailyMarketDataBatchExecutionTargetStatus.PLANNED;
        if (dailyRun != null) linkDailyRun(dailyRun);
    }

    public Long getId() {
        return id;
    }

    public DailyMarketDataBatchExecution getBatchExecution() {
        return batchExecution;
    }

    public LocalDate getTargetDay() {
        return targetDay;
    }

    public DailyMarketDataRun getDailyRun() {
        return dailyRun;
    }

    public DailyMarketDataTargetSelectionReason getSelectionReason() {
        return selectionReason;
    }

    public DailyMarketDataBatchExecutionTargetStatus getStatus() {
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

    public void start(Instant startedAt) {
        if (startedAt == null) throw new IllegalArgumentException("startedAt must not be null.");
        this.startedAt = startedAt;
        this.completedAt = null;
        this.durationMs = null;
        this.status = DailyMarketDataBatchExecutionTargetStatus.PROCESSING_TARGET;
    }

    public void complete(
        DailyMarketDataRun dailyRun,
        DailyMarketDataBatchExecutionTargetStatus status,
        Instant completedAt
    ) {
        if (dailyRun != null) linkDailyRun(dailyRun);
        if (startedAt == null || completedAt == null || completedAt.isBefore(startedAt)) {
            throw new IllegalArgumentException("A valid target execution time range is required.");
        }
        if (status == null) throw new IllegalArgumentException("status must not be null.");
        this.status = status;
        this.completedAt = completedAt;
        this.durationMs = Duration.between(startedAt, completedAt).toMillis();
    }

    public void failInterrupted(Instant detectedAt) {
        if (status != DailyMarketDataBatchExecutionTargetStatus.PROCESSING_TARGET) {
            throw new IllegalStateException("Only a processing execution target can be interrupted.");
        }
        if (startedAt == null || detectedAt == null || detectedAt.isBefore(startedAt)) {
            throw new IllegalArgumentException("A valid interruption time is required.");
        }
        status = DailyMarketDataBatchExecutionTargetStatus.FAILED;
        completedAt = detectedAt;
        durationMs = Duration.between(startedAt, detectedAt).toMillis();
    }

    public void linkDailyRun(DailyMarketDataRun dailyRun) {
        if (!targetDay.equals(dailyRun.getTargetDay())) {
            throw new IllegalArgumentException("Daily run target day must match the execution target day.");
        }
        if (!batchExecution.getScopeKey().equals(dailyRun.getScopeKey())) {
            throw new IllegalArgumentException(
                "Daily run scope must match the execution scope. executionScope="
                    + batchExecution.getScopeKey()
                    + ", runScope=" + dailyRun.getScopeKey()
            );
        }
        this.dailyRun = dailyRun;
    }
}
