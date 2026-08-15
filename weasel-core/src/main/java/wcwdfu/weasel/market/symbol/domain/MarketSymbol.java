package wcwdfu.weasel.market.symbol.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Enumerated;
import jakarta.persistence.EnumType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Objects;

@Entity
@Table(
    name = "market_symbol",
    uniqueConstraints = {
        @UniqueConstraint(name = "uk_market_symbol_listing_id", columnNames = {"listing_id"}),
        @UniqueConstraint(
            name = "uk_market_symbol_exchange_market_type_symbol",
            columnNames = {"exchange", "market_type", "symbol"}
        )
    }
)
public class MarketSymbol {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 30)
    private String exchange;

    @Column(name = "market_type", nullable = false, length = 30)
    private String marketType;

    @Column(name = "listing_id", nullable = false, length = 160)
    private String listingId;

    @Column(nullable = false, length = 40)
    private String symbol;

    @Column(name = "display_name", nullable = false, length = 160)
    private String displayName;

    @Column(name = "asset_class", nullable = false, length = 40)
    private String assetClass;

    @Column(name = "instrument_type", nullable = false, length = 60)
    private String instrumentType;

    @Column(name = "product_form", nullable = false, length = 30)
    private String productForm;

    @Column(name = "data_provider", length = 60)
    private String dataProvider;

    @Column(length = 20)
    private String currency;

    @Column(name = "base_asset", length = 30)
    private String baseAsset;

    @Column(name = "quote_asset", length = 30)
    private String quoteAsset;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private MarketSymbolStatus status;

    @Column(name = "provider_status", length = 40)
    private String providerStatus;

    @Column(name = "provider_listed_at")
    private Instant providerListedAt;

    @Column(name = "provider_delisted_at")
    private Instant providerDelistedAt;

    @Column(name = "first_seen_at", nullable = false)
    private Instant firstSeenAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "missing_observation_count", nullable = false)
    private int missingObservationCount;

    @Column(name = "last_missing_observation_date")
    private LocalDate lastMissingObservationDate;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected MarketSymbol() {
    }

    public MarketSymbol(
        Exchange exchange,
        MarketType marketType,
        String symbol,
        String baseAsset,
        String quoteAsset,
        MarketSymbolStatus status
    ) {
        this(
            binanceListingId(marketType, symbol),
            symbol,
            binanceDisplayName(marketType, symbol, baseAsset, quoteAsset),
            "crypto",
            exchange.name(),
            marketType.name(),
            instrumentType(marketType),
            productForm(marketType),
            "binance",
            quoteAsset,
            baseAsset,
            quoteAsset,
            status
        );
    }

    public MarketSymbol(
        String listingId,
        String symbol,
        String displayName,
        String assetClass,
        String exchange,
        String marketType,
        String instrumentType,
        String productForm,
        String dataProvider,
        String currency,
        String baseAsset,
        String quoteAsset,
        MarketSymbolStatus status
    ) {
        this.listingId = listingId;
        this.symbol = symbol;
        this.displayName = displayName;
        this.assetClass = normalizeAssetClass(assetClass);
        this.exchange = exchange;
        this.marketType = marketType;
        this.instrumentType = instrumentType;
        this.productForm = productForm;
        this.dataProvider = dataProvider;
        this.currency = currency;
        this.baseAsset = baseAsset;
        this.quoteAsset = quoteAsset;
        this.status = status;
        this.providerStatus = status.name();
    }

    public Long getId() {
        return id;
    }

    public MarketType getMarketType() {
        return MarketType.valueOf(marketType);
    }

    public String getExchangeCode() {
        return exchange;
    }

    public String getMarketTypeCode() {
        return marketType;
    }

    public String getListingId() {
        return listingId;
    }

    public String getSymbol() {
        return symbol;
    }

    public String getDisplayName() {
        return displayName;
    }

    public String getAssetClass() {
        return assetClass;
    }

    public String getInstrumentType() {
        return instrumentType;
    }

    public String getProductForm() {
        return productForm;
    }

    public String getDataProvider() {
        return dataProvider;
    }

    public String getCurrency() {
        return currency;
    }

    public String getBaseAsset() {
        return baseAsset;
    }

    public String getQuoteAsset() {
        return quoteAsset;
    }

    public MarketSymbolStatus getStatus() {
        return status;
    }

    public String getProviderStatus() {
        return providerStatus;
    }

    public Instant getProviderListedAt() {
        return providerListedAt;
    }

    public Instant getProviderDelistedAt() {
        return providerDelistedAt;
    }

    public Instant getFirstSeenAt() {
        return firstSeenAt;
    }

    public Instant getLastSeenAt() {
        return lastSeenAt;
    }

    public int getMissingObservationCount() {
        return missingObservationCount;
    }

    public LocalDate getLastMissingObservationDate() {
        return lastMissingObservationDate;
    }

    public void updateMetadata(String baseAsset, String quoteAsset, MarketSymbolStatus status) {
        this.baseAsset = baseAsset;
        this.quoteAsset = quoteAsset;
        this.currency = quoteAsset;
        this.status = status;
        if ("BINANCE".equals(exchange) && baseAsset != null && quoteAsset != null) {
            this.displayName = binanceDisplayName(MarketType.valueOf(marketType), symbol, baseAsset, quoteAsset);
        }
    }

    public boolean observeProviderState(
        String baseAsset,
        String quoteAsset,
        MarketSymbolStatus status,
        String providerStatus,
        Instant providerListedAt,
        Instant providerDelistedAt,
        Instant observedAt
    ) {
        boolean statusChanged = this.status != status || !Objects.equals(this.providerStatus, providerStatus);
        updateMetadata(baseAsset, quoteAsset, status);
        this.providerStatus = providerStatus;
        this.providerListedAt = providerListedAt;
        this.providerDelistedAt = providerDelistedAt;
        if (firstSeenAt == null) {
            firstSeenAt = observedAt;
        }
        lastSeenAt = observedAt;
        missingObservationCount = 0;
        lastMissingObservationDate = null;
        return statusChanged;
    }

    public boolean recordMissingObservation(int delistedThreshold, Instant observedAt) {
        if (delistedThreshold < 1) {
            throw new IllegalArgumentException("delistedThreshold must be greater than zero.");
        }
        LocalDate observationDate = observedAt.atZone(ZoneOffset.UTC).toLocalDate();
        if (lastMissingObservationDate != null && !observationDate.isAfter(lastMissingObservationDate)) {
            return false;
        }
        lastMissingObservationDate = observationDate;
        missingObservationCount++;
        if (missingObservationCount < delistedThreshold || status == MarketSymbolStatus.DELISTED) {
            return false;
        }
        status = MarketSymbolStatus.DELISTED;
        providerStatus = "MISSING_FROM_EXCHANGE_INFO";
        providerDelistedAt = observedAt;
        return true;
    }

    private static String normalizeAssetClass(String assetClass) {
        return assetClass != null && "stock".equalsIgnoreCase(assetClass.trim())
            ? "equity"
            : assetClass;
    }

    private static String binanceListingId(MarketType marketType, String symbol) {
        String normalized = symbol.toLowerCase(java.util.Locale.ROOT);
        return switch (marketType) {
            case SPOT -> "binance-spot-" + normalized;
            case USD_M_FUTURES -> "binance-perp-" + normalized;
            case COIN_M_FUTURES -> "binance-coinm-perp-" + normalized;
        };
    }

    private static String instrumentType(MarketType marketType) {
        return switch (marketType) {
            case SPOT -> "spot_pair";
            case USD_M_FUTURES -> "perpetual_future";
            case COIN_M_FUTURES -> "futures_contract";
        };
    }

    private static String binanceDisplayName(
        MarketType marketType,
        String symbol,
        String baseAsset,
        String quoteAsset
    ) {
        if (baseAsset == null || quoteAsset == null) {
            return symbol;
        }
        String displayName = baseAsset + "/" + quoteAsset;
        return marketType == MarketType.SPOT ? displayName : displayName + " Perp";
    }

    private static String productForm(MarketType marketType) {
        return switch (marketType) {
            case SPOT -> "cash";
            case USD_M_FUTURES, COIN_M_FUTURES -> "derivative";
        };
    }

    @PrePersist
    void onCreate() {
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
        if (firstSeenAt == null) {
            firstSeenAt = now;
        }
        if (lastSeenAt == null) {
            lastSeenAt = now;
        }
    }

    @PreUpdate
    void onUpdate() {
        this.updatedAt = Instant.now();
    }
}
