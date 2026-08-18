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
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.time.LocalDate;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;

@Entity
@Table(
    name = "daily_market_symbol_lifecycle_event",
    uniqueConstraints = @UniqueConstraint(
        name = "uk_daily_market_symbol_lifecycle_event_run_symbol_type",
        columnNames = {"daily_run_id", "market_symbol_id", "event_type"}
    )
)
public class DailyMarketDataSymbolLifecycleEvent {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 40)
    private DailyMarketDataSymbolLifecycleEventType eventType;

    @Column(name = "target_day", nullable = false)
    private LocalDate targetDay;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "daily_run_id", nullable = false)
    private DailyMarketDataRun dailyRun;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    private MarketSymbol marketSymbol;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "reason_code", length = 100)
    private DailyMarketDataSymbolLifecycleReasonCode reasonCode;

    protected DailyMarketDataSymbolLifecycleEvent() {
    }

    public DailyMarketDataSymbolLifecycleEvent(
        DailyMarketDataSymbolLifecycleEventType eventType,
        DailyMarketDataRun dailyRun,
        MarketSymbol marketSymbol,
        Instant occurredAt,
        DailyMarketDataSymbolLifecycleReasonCode reasonCode
    ) {
        if (eventType == null || dailyRun == null || marketSymbol == null || occurredAt == null) {
            throw new IllegalArgumentException("Lifecycle event type, run, symbol, and occurredAt are required.");
        }
        if (eventType == DailyMarketDataSymbolLifecycleEventType.NEW && reasonCode != null) {
            throw new IllegalArgumentException("NEW lifecycle events must not have a reason code.");
        }
        if (eventType == DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED
            && reasonCode == null) {
            throw new IllegalArgumentException("UNSUPPORTED_COMPLETED lifecycle events require a reason code.");
        }
        this.eventType = eventType;
        this.targetDay = dailyRun.getTargetDay();
        this.dailyRun = dailyRun;
        this.marketSymbol = marketSymbol;
        this.occurredAt = occurredAt;
        this.reasonCode = reasonCode;
    }

    public Long getId() {
        return id;
    }

    public DailyMarketDataSymbolLifecycleEventType getEventType() {
        return eventType;
    }

    public LocalDate getTargetDay() {
        return targetDay;
    }

    public DailyMarketDataRun getDailyRun() {
        return dailyRun;
    }

    public MarketSymbol getMarketSymbol() {
        return marketSymbol;
    }

    public Instant getOccurredAt() {
        return occurredAt;
    }

    public DailyMarketDataSymbolLifecycleReasonCode getReasonCode() {
        return reasonCode;
    }
}
