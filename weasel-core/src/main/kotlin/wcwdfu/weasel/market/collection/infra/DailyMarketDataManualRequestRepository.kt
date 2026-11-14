package wcwdfu.weasel.market.collection.infra

import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest

interface DailyMarketDataManualRequestRepository

    : JpaRepository<DailyMarketDataManualRequest, Long> {
    fun findAllByOrderByCreatedAtDescIdDesc(pageable: Pageable?): Page<DailyMarketDataManualRequest>
}
