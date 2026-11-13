package wcwdfu.weasel.market.candle.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "kline_interval")
class KlineInterval {
    @Id
    @Column(length = 10)
    var code: String? = null
        protected set

    @Column(name = "duration_minutes")
    var durationMinutes: Int? = null
        protected set

    @Column(nullable = false)
    var enabled: Boolean = false
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(code: String?, durationMinutes: Int?, enabled: Boolean) {
        this.code = code
        this.durationMinutes = durationMinutes
        this.enabled = enabled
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
