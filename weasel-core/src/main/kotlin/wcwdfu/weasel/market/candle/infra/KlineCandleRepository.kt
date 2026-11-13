package wcwdfu.weasel.market.candle.infra

import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.market.candle.domain.KlineCandle
import wcwdfu.weasel.market.candle.domain.KlineCandleId
import java.time.Instant

interface KlineCandleRepository : JpaRepository<KlineCandle, KlineCandleId> {
    fun findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeBetweenOrderByIdOpenTimeAsc(
        marketSymbolId: Long?,
        interval: String?,
        openTimeFrom: Instant?,
        openTimeTo: Instant?
    ): MutableList<KlineCandle>

    fun findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
        marketSymbolId: Long?,
        interval: String?,
        openTimeTo: Instant?,
        pageable: Pageable?
    ): MutableList<KlineCandle>
}
