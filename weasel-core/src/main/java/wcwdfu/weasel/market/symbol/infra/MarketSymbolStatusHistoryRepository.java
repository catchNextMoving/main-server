package wcwdfu.weasel.market.symbol.infra;

import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.market.symbol.domain.MarketSymbolStatusHistory;

public interface MarketSymbolStatusHistoryRepository extends JpaRepository<MarketSymbolStatusHistory, Long> {
}
