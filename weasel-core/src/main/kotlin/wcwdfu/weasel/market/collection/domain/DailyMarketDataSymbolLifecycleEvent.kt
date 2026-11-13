package wcwdfu.weasel.market.collection.domain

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
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint

import jakarta.persistence.*
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import java.time.Instant
import java.time.LocalDate

@Entity
@Table(
    name = "daily_market_symbol_lifecycle_event",
    uniqueConstraints = [UniqueConstraint(
        name = "uk_daily_market_symbol_lifecycle_event_run_symbol_type",
        columnNames = ["daily_run_id", "market_symbol_id", "event_type"]
    )]
)
class DailyMarketDataSymbolLifecycleEvent {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "event_type", nullable = false, length = 40)
    var eventType: DailyMarketDataSymbolLifecycleEventType? = null
        protected set

    @Column(name = "target_day", nullable = false)
    var targetDay: LocalDate? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "daily_run_id", nullable = false)
    var dailyRun: DailyMarketDataRun? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    var marketSymbol: MarketSymbol? = null
        protected set

    @Column(name = "occurred_at", nullable = false)
    var occurredAt: Instant? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "reason_code", length = 100)
    var reasonCode: DailyMarketDataSymbolLifecycleReasonCode? = null
        protected set

    protected constructor()

    constructor(
        eventType: DailyMarketDataSymbolLifecycleEventType,
        dailyRun: DailyMarketDataRun,
        marketSymbol: MarketSymbol,
        occurredAt: Instant,
        reasonCode: DailyMarketDataSymbolLifecycleReasonCode?
    ) {
        require(!(eventType == null || dailyRun == null || marketSymbol == null || occurredAt == null)) { "Lifecycle event type, run, symbol, and occurredAt are required." }
        require(!(eventType == DailyMarketDataSymbolLifecycleEventType.NEW && reasonCode != null)) { "NEW lifecycle events must not have a reason code." }
        require(
            !(eventType == DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED
                    && reasonCode == null)
        ) { "UNSUPPORTED_COMPLETED lifecycle events require a reason code." }
        this.eventType = eventType
        this.targetDay = dailyRun.targetDay
        this.dailyRun = dailyRun
        this.marketSymbol = marketSymbol
        this.occurredAt = occurredAt
        this.reasonCode = reasonCode
    }
}
