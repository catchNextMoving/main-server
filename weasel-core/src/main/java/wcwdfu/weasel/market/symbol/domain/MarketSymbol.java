package wcwdfu.weasel.market.symbol.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;

@Entity
@Table(
    name = "market_symbol",
    uniqueConstraints = {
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

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private Exchange exchange;

    @Enumerated(EnumType.STRING)
    @Column(name = "market_type", nullable = false, length = 30)
    private MarketType marketType;

    @Column(nullable = false, length = 40)
    private String symbol;

    @Column(name = "base_asset", length = 30)
    private String baseAsset;

    @Column(name = "quote_asset", length = 30)
    private String quoteAsset;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private MarketSymbolStatus status;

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
        this.exchange = exchange;
        this.marketType = marketType;
        this.symbol = symbol;
        this.baseAsset = baseAsset;
        this.quoteAsset = quoteAsset;
        this.status = status;
    }

    public Long getId() {
        return id;
    }

    public Exchange getExchange() {
        return exchange;
    }

    public MarketType getMarketType() {
        return marketType;
    }

    public String getSymbol() {
        return symbol;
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

    public void updateMetadata(String baseAsset, String quoteAsset, MarketSymbolStatus status) {
        this.baseAsset = baseAsset;
        this.quoteAsset = quoteAsset;
        this.status = status;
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
