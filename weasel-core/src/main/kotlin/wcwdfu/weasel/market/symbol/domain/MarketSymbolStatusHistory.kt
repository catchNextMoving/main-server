package wcwdfu.weasel.market.symbol.domain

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
import jakarta.persistence.PrePersist
import jakarta.persistence.Table

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "market_symbol_status_history")
class MarketSymbolStatusHistory {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "market_symbol_id", nullable = false)
    var marketSymbol: MarketSymbol? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var status: MarketSymbolStatus? = null
        protected set

    @Column(name = "provider_status", length = 40)
    var providerStatus: String? = null
        protected set

    @Column(name = "observed_at", nullable = false)
    var observedAt: Instant? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    protected constructor()

    constructor(
        marketSymbol: MarketSymbol?,
        status: MarketSymbolStatus?,
        providerStatus: String?,
        observedAt: Instant?
    ) {
        this.marketSymbol = marketSymbol
        this.status = status
        this.providerStatus = providerStatus
        this.observedAt = observedAt
    }

    @PrePersist
    fun onCreate() { createdAt = Instant.now() }
}
