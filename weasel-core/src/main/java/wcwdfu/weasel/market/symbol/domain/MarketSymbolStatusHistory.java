package wcwdfu.weasel.market.symbol.domain;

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
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "market_symbol_status_history")
public class MarketSymbolStatusHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    private MarketSymbol marketSymbol;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private MarketSymbolStatus status;

    @Column(name = "provider_status", length = 40)
    private String providerStatus;

    @Column(name = "observed_at", nullable = false)
    private Instant observedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected MarketSymbolStatusHistory() {
    }

    public MarketSymbolStatusHistory(
        MarketSymbol marketSymbol,
        MarketSymbolStatus status,
        String providerStatus,
        Instant observedAt
    ) {
        this.marketSymbol = marketSymbol;
        this.status = status;
        this.providerStatus = providerStatus;
        this.observedAt = observedAt;
    }

    public Long getId() {
        return id;
    }

    public MarketSymbol getMarketSymbol() {
        return marketSymbol;
    }

    public MarketSymbolStatus getStatus() {
        return status;
    }

    public String getProviderStatus() {
        return providerStatus;
    }

    public Instant getObservedAt() {
        return observedAt;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
    }
}
