package wcwdfu.weasel.market.candle.domain;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.MapsId;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.math.BigDecimal;
import java.time.Instant;
import wcwdfu.weasel.market.datafile.domain.MarketDataFile;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;

@Entity
@Table(name = "kline_candle")
public class KlineCandle {

    @EmbeddedId
    private KlineCandleId id;

    @MapsId("marketSymbolId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    private MarketSymbol marketSymbol;

    @Column(name = "close_time", nullable = false)
    private Instant closeTime;

    @Column(name = "source_open_time", nullable = false)
    private long sourceOpenTime;

    @Column(name = "source_close_time", nullable = false)
    private long sourceCloseTime;

    @Enumerated(EnumType.STRING)
    @Column(name = "source_time_unit", nullable = false, length = 20)
    private SourceTimeUnit sourceTimeUnit;

    @Column(name = "open_price", nullable = false, precision = 38, scale = 18)
    private BigDecimal openPrice;

    @Column(name = "high_price", nullable = false, precision = 38, scale = 18)
    private BigDecimal highPrice;

    @Column(name = "low_price", nullable = false, precision = 38, scale = 18)
    private BigDecimal lowPrice;

    @Column(name = "close_price", nullable = false, precision = 38, scale = 18)
    private BigDecimal closePrice;

    @Column(nullable = false, precision = 38, scale = 18)
    private BigDecimal volume;

    @Column(name = "quote_asset_volume", precision = 38, scale = 18)
    private BigDecimal quoteAssetVolume;

    @Column(name = "trade_count")
    private Long tradeCount;

    @Column(name = "legacy_trade_count")
    private Integer legacyTradeCount;

    @Column(name = "is_complete", nullable = false)
    private boolean complete = true;

    @Column(name = "taker_buy_base_volume", precision = 38, scale = 18)
    private BigDecimal takerBuyBaseVolume;

    @Column(name = "taker_buy_quote_volume", precision = 38, scale = 18)
    private BigDecimal takerBuyQuoteVolume;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_file_id")
    private MarketDataFile sourceFile;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected KlineCandle() {
    }

    public KlineCandle(
        KlineCandleId id,
        MarketSymbol marketSymbol,
        Instant closeTime,
        long sourceOpenTime,
        long sourceCloseTime,
        SourceTimeUnit sourceTimeUnit,
        BigDecimal openPrice,
        BigDecimal highPrice,
        BigDecimal lowPrice,
        BigDecimal closePrice,
        BigDecimal volume,
        BigDecimal quoteAssetVolume,
        Long tradeCount,
        BigDecimal takerBuyBaseVolume,
        BigDecimal takerBuyQuoteVolume,
        MarketDataFile sourceFile
    ) {
        this.id = id;
        this.marketSymbol = marketSymbol;
        this.closeTime = closeTime;
        this.sourceOpenTime = sourceOpenTime;
        this.sourceCloseTime = sourceCloseTime;
        this.sourceTimeUnit = sourceTimeUnit;
        this.openPrice = openPrice;
        this.highPrice = highPrice;
        this.lowPrice = lowPrice;
        this.closePrice = closePrice;
        this.volume = volume;
        this.quoteAssetVolume = quoteAssetVolume;
        this.tradeCount = tradeCount;
        this.takerBuyBaseVolume = takerBuyBaseVolume;
        this.takerBuyQuoteVolume = takerBuyQuoteVolume;
        this.sourceFile = sourceFile;
    }

    public KlineCandleId getId() {
        return id;
    }

    public MarketSymbol getMarketSymbol() {
        return marketSymbol;
    }

    public Instant getCloseTime() {
        return closeTime;
    }

    public BigDecimal getOpenPrice() {
        return openPrice;
    }

    public BigDecimal getHighPrice() {
        return highPrice;
    }

    public BigDecimal getLowPrice() {
        return lowPrice;
    }

    public BigDecimal getClosePrice() {
        return closePrice;
    }

    public BigDecimal getVolume() {
        return volume;
    }

    public Long getTradeCount() {
        return tradeCount != null ? tradeCount : legacyTradeCount == null ? null : legacyTradeCount.longValue();
    }

    public MarketDataFile getSourceFile() {
        return sourceFile;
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
