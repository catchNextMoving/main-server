package wcwdfu.weasel.search.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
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

import jakarta.persistence.*
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import wcwdfu.weasel.market.candle.domain.KlineInterval
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import java.time.Instant

@Entity
@Table(
    name = "chart_window_feature", uniqueConstraints = [UniqueConstraint(
        name = "uk_chart_window_feature_natural_key",
        columnNames = ["market_symbol_id", "interval_code", "window_start_time", "window_bars", "feature_version"
        ]
    )]
)
class ChartWindowFeature {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    var marketSymbol: MarketSymbol? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "interval_code", nullable = false)
    var interval: KlineInterval? = null
        protected set

    @Column(name = "window_start_time", nullable = false)
    var windowStartTime: Instant? = null
        protected set

    @Column(name = "window_end_time", nullable = false)
    var windowEndTime: Instant? = null
        protected set

    @Column(name = "window_bars", nullable = false)
    var windowBars: Int = 0
        protected set

    @Column(name = "feature_version", nullable = false, length = 40)
    var featureVersion: String? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "shape_feature_json", columnDefinition = "jsonb")
    var shapeFeatureJson: MutableMap<String, Any?>? = null
        protected set

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "event_summary_json", columnDefinition = "jsonb")
    var eventSummaryJson: MutableMap<String, Any?>? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        protected set

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
        protected set

    protected constructor()

    constructor(
        marketSymbol: MarketSymbol?,
        interval: KlineInterval?,
        windowStartTime: Instant?,
        windowEndTime: Instant?,
        windowBars: Int,
        featureVersion: String?,
        shapeFeatureJson: MutableMap<String, Any?>?,
        eventSummaryJson: MutableMap<String, Any?>?
    ) {
        this.marketSymbol = marketSymbol
        this.interval = interval
        this.windowStartTime = windowStartTime
        this.windowEndTime = windowEndTime
        this.windowBars = windowBars
        this.featureVersion = featureVersion
        this.shapeFeatureJson = shapeFeatureJson
        this.eventSummaryJson = eventSummaryJson
    }

    fun updateFeatures(
        windowEndTime: Instant?,
        shapeFeatureJson: MutableMap<String, Any?>?,
        eventSummaryJson: MutableMap<String, Any?>?
    ) {
        this.windowEndTime = windowEndTime
        this.shapeFeatureJson = shapeFeatureJson
        this.eventSummaryJson = eventSummaryJson
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        this.createdAt = now
        this.updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { this.updatedAt = Instant.now() }
}
