package wcwdfu.weasel.search.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.Map;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import wcwdfu.weasel.market.candle.domain.KlineInterval;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;

@Entity
@Table(
    name = "chart_window_feature",
    uniqueConstraints = {
        @UniqueConstraint(
            name = "uk_chart_window_feature_natural_key",
            columnNames = {
                "market_symbol_id",
                "interval_code",
                "window_start_time",
                "window_bars",
                "feature_version"
            }
        )
    }
)
public class ChartWindowFeature {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    private MarketSymbol marketSymbol;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "interval_code", nullable = false)
    private KlineInterval interval;

    @Column(name = "window_start_time", nullable = false)
    private Instant windowStartTime;

    @Column(name = "window_end_time", nullable = false)
    private Instant windowEndTime;

    @Column(name = "window_bars", nullable = false)
    private int windowBars;

    @Column(name = "feature_version", nullable = false, length = 40)
    private String featureVersion;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "shape_feature_json", columnDefinition = "jsonb")
    private Map<String, Object> shapeFeatureJson;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "event_summary_json", columnDefinition = "jsonb")
    private Map<String, Object> eventSummaryJson;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ChartWindowFeature() {
    }

    public ChartWindowFeature(
        MarketSymbol marketSymbol,
        KlineInterval interval,
        Instant windowStartTime,
        Instant windowEndTime,
        int windowBars,
        String featureVersion,
        Map<String, Object> shapeFeatureJson,
        Map<String, Object> eventSummaryJson
    ) {
        this.marketSymbol = marketSymbol;
        this.interval = interval;
        this.windowStartTime = windowStartTime;
        this.windowEndTime = windowEndTime;
        this.windowBars = windowBars;
        this.featureVersion = featureVersion;
        this.shapeFeatureJson = shapeFeatureJson;
        this.eventSummaryJson = eventSummaryJson;
    }

    public Long getId() {
        return id;
    }

    public MarketSymbol getMarketSymbol() {
        return marketSymbol;
    }

    public KlineInterval getInterval() {
        return interval;
    }

    public Instant getWindowStartTime() {
        return windowStartTime;
    }

    public Instant getWindowEndTime() {
        return windowEndTime;
    }

    public int getWindowBars() {
        return windowBars;
    }

    public String getFeatureVersion() {
        return featureVersion;
    }

    public Map<String, Object> getShapeFeatureJson() {
        return shapeFeatureJson;
    }

    public Map<String, Object> getEventSummaryJson() {
        return eventSummaryJson;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void updateFeatures(
        Instant windowEndTime,
        Map<String, Object> shapeFeatureJson,
        Map<String, Object> eventSummaryJson
    ) {
        this.windowEndTime = windowEndTime;
        this.shapeFeatureJson = shapeFeatureJson;
        this.eventSummaryJson = eventSummaryJson;
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
