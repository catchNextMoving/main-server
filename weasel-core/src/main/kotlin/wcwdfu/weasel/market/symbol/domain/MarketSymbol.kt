package wcwdfu.weasel.market.symbol.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Enumerated
import jakarta.persistence.EnumType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table
import jakarta.persistence.UniqueConstraint

import jakarta.persistence.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@Entity
@Table(
    name = "market_symbol",
    uniqueConstraints = [UniqueConstraint(
        name = "uk_market_symbol_listing_id",
        columnNames = ["listing_id"]
    ), UniqueConstraint(
        name = "uk_market_symbol_exchange_market_type_symbol",
        columnNames = ["exchange", "market_type", "symbol"]
    )]
)
class MarketSymbol {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @Column(nullable = false, length = 30)
    private var exchange: String? = null

    @Column(name = "market_type", nullable = false, length = 30)
    private var marketType: String? = null

    @Column(name = "listing_id", nullable = false, length = 160)
    var listingId: String? = null
        protected set

    @Column(nullable = false, length = 40)
    var symbol: String? = null
        protected set

    @Column(name = "display_name", nullable = false, length = 160)
    var displayName: String? = null
        protected set

    @Column(name = "asset_class", nullable = false, length = 40)
    var assetClass: String? = null
        protected set

    @Column(name = "instrument_type", nullable = false, length = 60)
    var instrumentType: String? = null
        protected set

    @Column(name = "product_form", nullable = false, length = 30)
    var productForm: String? = null
        protected set

    @Column(name = "data_provider", length = 60)
    var dataProvider: String? = null
        protected set

    @Column(length = 20)
    var currency: String? = null
        protected set

    @Column(name = "base_asset", length = 30)
    var baseAsset: String? = null
        protected set

    @Column(name = "quote_asset", length = 30)
    var quoteAsset: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var status: MarketSymbolStatus? = null
        protected set

    @Column(name = "provider_status", length = 40)
    var providerStatus: String? = null
        protected set

    @Column(name = "provider_listed_at")
    var providerListedAt: Instant? = null
        protected set

    @Column(name = "provider_delisted_at")
    var providerDelistedAt: Instant? = null
        protected set

    @Column(name = "first_seen_at", nullable = false)
    var firstSeenAt: Instant? = null
        protected set

    @Column(name = "last_seen_at", nullable = false)
    var lastSeenAt: Instant? = null
        protected set

    @Column(name = "missing_observation_count", nullable = false)
    var missingObservationCount: Int = 0
        protected set

    @Column(name = "last_missing_observation_date")
    var lastMissingObservationDate: LocalDate? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(
        exchange: Exchange,
        marketType: MarketType,
        symbol: String,
        baseAsset: String?,
        quoteAsset: String?,
        status: MarketSymbolStatus
    ) : this(
        binanceListingId(marketType, symbol),
        symbol,
        binanceDisplayName(marketType, symbol, baseAsset, quoteAsset),
        "crypto",
        exchange.name,
        marketType.name,
        instrumentType(marketType),
        productForm(marketType),
        "binance",
        quoteAsset,
        baseAsset,
        quoteAsset,
        status
    )

    constructor(
        listingId: String?,
        symbol: String?,
        displayName: String?,
        assetClass: String?,
        exchange: String?,
        marketType: String?,
        instrumentType: String?,
        productForm: String?,
        dataProvider: String?,
        currency: String?,
        baseAsset: String?,
        quoteAsset: String?,
        status: MarketSymbolStatus
    ) {
        this.listingId = listingId
        this.symbol = symbol
        this.displayName = displayName
        this.assetClass = normalizeAssetClass(assetClass)
        this.exchange = exchange
        this.marketType = marketType
        this.instrumentType = instrumentType
        this.productForm = productForm
        this.dataProvider = dataProvider
        this.currency = currency
        this.baseAsset = baseAsset
        this.quoteAsset = quoteAsset
        this.status = status
        this.providerStatus = status.name
    }

    val exchangeCode: String? get() = exchange
    val marketTypeCode: String? get() = marketType

    fun getMarketType(): MarketType { return MarketType.valueOf(this.marketTypeCode!!) }

    fun updateMetadata(baseAsset: String?, quoteAsset: String?, status: MarketSymbolStatus?) {
        this.baseAsset = baseAsset
        this.quoteAsset = quoteAsset
        this.currency = quoteAsset
        this.status = status
        if ("BINANCE" == this.exchangeCode && baseAsset != null && quoteAsset != null) {
            this.displayName = binanceDisplayName(
                MarketType.valueOf(
                    this.marketTypeCode!!
                ), symbol, baseAsset, quoteAsset
            )
        }
    }

    fun observeProviderState(
        baseAsset: String?,
        quoteAsset: String?,
        status: MarketSymbolStatus?,
        providerStatus: String?,
        providerListedAt: Instant?,
        providerDelistedAt: Instant?,
        observedAt: Instant?
    ): Boolean {
        val statusChanged = this.status != status || this.providerStatus != providerStatus
        updateMetadata(baseAsset, quoteAsset, status)
        this.providerStatus = providerStatus
        this.providerListedAt = providerListedAt
        this.providerDelistedAt = providerDelistedAt
        if (firstSeenAt == null) firstSeenAt = observedAt
        lastSeenAt = observedAt
        missingObservationCount = 0
        lastMissingObservationDate = null
        return statusChanged
    }

    fun recordMissingObservation(delistedThreshold: Int, observedAt: Instant): Boolean {
        require(delistedThreshold >= 1) { "delistedThreshold must be greater than zero." }
        val observationDate = observedAt.atZone(ZoneOffset.UTC).toLocalDate()
        if (lastMissingObservationDate != null && !observationDate.isAfter(lastMissingObservationDate)) return false
        lastMissingObservationDate = observationDate
        missingObservationCount++
        if (missingObservationCount < delistedThreshold || status == MarketSymbolStatus.DELISTED) return false
        status = MarketSymbolStatus.DELISTED
        providerStatus = "MISSING_FROM_EXCHANGE_INFO"
        providerDelistedAt = observedAt
        return true
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        this.createdAt = now
        this.updatedAt = now
        if (firstSeenAt == null) firstSeenAt = now
        if (lastSeenAt == null) lastSeenAt = now
    }

    @PreUpdate
    fun onUpdate() { this.updatedAt = Instant.now() }

    companion object {
        private fun normalizeAssetClass(assetClass: String?): String? {
            return if (assetClass != null && "stock".equals(assetClass.trim { it <= ' ' }, ignoreCase = true))
                "equity"
            else
                assetClass
        }

        private fun binanceListingId(marketType: MarketType, symbol: String): String {
            val normalized: String = symbol.lowercase()
            return when (marketType) {
                MarketType.SPOT -> "binance-spot-" + normalized
                MarketType.USD_M_FUTURES -> "binance-perp-" + normalized
                MarketType.COIN_M_FUTURES -> "binance-coinm-perp-" + normalized
            }
        }

        private fun instrumentType(marketType: MarketType): String {
            return when (marketType) {
                MarketType.SPOT -> "spot_pair"
                MarketType.USD_M_FUTURES -> "perpetual_future"
                MarketType.COIN_M_FUTURES -> "futures_contract"
            }
        }

        private fun binanceDisplayName(
            marketType: MarketType?,
            symbol: String?,
            baseAsset: String?,
            quoteAsset: String?
        ): String? {
            if (baseAsset == null || quoteAsset == null) return symbol
            val displayName = baseAsset + "/" + quoteAsset
            return if (marketType == MarketType.SPOT) displayName else displayName + " Perp"
        }

        private fun productForm(marketType: MarketType): String {
            return when (marketType) {
                MarketType.SPOT -> "cash"
                MarketType.USD_M_FUTURES, MarketType.COIN_M_FUTURES -> "derivative"
            }
        }
    }
}
