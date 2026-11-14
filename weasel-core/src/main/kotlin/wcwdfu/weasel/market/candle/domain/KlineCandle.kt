package wcwdfu.weasel.market.candle.domain

import jakarta.persistence.Column
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.MapsId
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table

import jakarta.persistence.*
import wcwdfu.weasel.market.datafile.domain.MarketDataFile
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import java.math.BigDecimal
import java.time.Instant

@Entity
@Table(name = "kline_candle")
class KlineCandle {
    @EmbeddedId
    var id: KlineCandleId? = null
        protected set

    @MapsId("marketSymbolId")
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    var marketSymbol: MarketSymbol? = null
        protected set

    @Column(name = "close_time", nullable = false)
    var closeTime: Instant? = null
        protected set

    @Column(name = "source_open_time", nullable = false)
    private var sourceOpenTime: Long = 0

    @Column(name = "source_close_time", nullable = false)
    private var sourceCloseTime: Long = 0

    @Enumerated(EnumType.STRING)
    @Column(name = "source_time_unit", nullable = false, length = 20)
    private var sourceTimeUnit: SourceTimeUnit? = null

    @Column(name = "open_price", nullable = false, precision = 38, scale = 18)
    var openPrice: BigDecimal? = null
        protected set

    @Column(name = "high_price", nullable = false, precision = 38, scale = 18)
    var highPrice: BigDecimal? = null
        protected set

    @Column(name = "low_price", nullable = false, precision = 38, scale = 18)
    var lowPrice: BigDecimal? = null
        protected set

    @Column(name = "close_price", nullable = false, precision = 38, scale = 18)
    var closePrice: BigDecimal? = null
        protected set

    @Column(nullable = false, precision = 38, scale = 18)
    var volume: BigDecimal? = null
        protected set

    @Column(name = "quote_asset_volume", precision = 38, scale = 18)
    private var quoteAssetVolume: BigDecimal? = null

    @Column(name = "trade_count")
    var tradeCount: Long? = null
        protected set

    @Column(name = "is_complete", nullable = false)
    private var complete = true

    @Column(name = "taker_buy_base_volume", precision = 38, scale = 18)
    private var takerBuyBaseVolume: BigDecimal? = null

    @Column(name = "taker_buy_quote_volume", precision = 38, scale = 18)
    private var takerBuyQuoteVolume: BigDecimal? = null

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_file_id")
    var sourceFile: MarketDataFile? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(
        id: KlineCandleId?,
        marketSymbol: MarketSymbol?,
        closeTime: Instant?,
        sourceOpenTime: Long,
        sourceCloseTime: Long,
        sourceTimeUnit: SourceTimeUnit?,
        openPrice: BigDecimal?,
        highPrice: BigDecimal?,
        lowPrice: BigDecimal?,
        closePrice: BigDecimal?,
        volume: BigDecimal?,
        quoteAssetVolume: BigDecimal?,
        tradeCount: Long?,
        takerBuyBaseVolume: BigDecimal?,
        takerBuyQuoteVolume: BigDecimal?,
        sourceFile: MarketDataFile?
    ) {
        this.id = id
        this.marketSymbol = marketSymbol
        this.closeTime = closeTime
        this.sourceOpenTime = sourceOpenTime
        this.sourceCloseTime = sourceCloseTime
        this.sourceTimeUnit = sourceTimeUnit
        this.openPrice = openPrice
        this.highPrice = highPrice
        this.lowPrice = lowPrice
        this.closePrice = closePrice
        this.volume = volume
        this.quoteAssetVolume = quoteAssetVolume
        this.tradeCount = tradeCount
        this.takerBuyBaseVolume = takerBuyBaseVolume
        this.takerBuyQuoteVolume = takerBuyQuoteVolume
        this.sourceFile = sourceFile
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
