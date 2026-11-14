package wcwdfu.weasel.market.candle.infra

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.market.candle.domain.KlineInterval

interface KlineIntervalRepository : JpaRepository<KlineInterval, String> {
    fun findByCodeInAndEnabledTrue(codes: MutableCollection<String>?): MutableList<KlineInterval>

    fun findByEnabledTrueOrderByDurationMinutesAsc(): MutableList<KlineInterval>
}
