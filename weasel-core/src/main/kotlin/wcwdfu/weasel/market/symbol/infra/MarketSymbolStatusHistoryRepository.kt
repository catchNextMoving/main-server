package wcwdfu.weasel.market.symbol.infra

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatusHistory

interface MarketSymbolStatusHistoryRepository : JpaRepository<MarketSymbolStatusHistory, Long>
