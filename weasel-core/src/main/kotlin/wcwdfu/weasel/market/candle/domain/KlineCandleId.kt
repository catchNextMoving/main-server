package wcwdfu.weasel.market.candle.domain

import java.util.Objects

import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import java.io.Serializable
import java.time.Instant
import java.util.*

@Embeddable
class KlineCandleId : Serializable {
    @Column(name = "market_symbol_id", nullable = false)
    var marketSymbolId: Long? = null
        protected set

    @Column(name = "interval_code", nullable = false, length = 10)
    var interval: String? = null
        protected set

    @Column(name = "open_time", nullable = false)
    var openTime: Instant? = null
        protected set

    protected constructor()

    constructor(marketSymbolId: Long?, interval: String?, openTime: Instant?) {
        this.marketSymbolId = marketSymbolId
        this.interval = interval
        this.openTime = openTime
    }

    override fun equals(o: Any?): Boolean {
        if (this === o) return true
        if (o !is KlineCandleId) return false
        return marketSymbolId == o.marketSymbolId
                && interval == o.interval
                && openTime == o.openTime
    }

    override fun hashCode(): Int { return Objects.hash(marketSymbolId, interval, openTime) }
}
