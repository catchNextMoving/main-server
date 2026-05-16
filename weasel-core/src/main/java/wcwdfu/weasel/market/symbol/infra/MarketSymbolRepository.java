package wcwdfu.weasel.market.symbol.infra;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public interface MarketSymbolRepository extends JpaRepository<MarketSymbol, Long> {

    Optional<MarketSymbol> findByExchangeAndMarketTypeAndSymbol(
        Exchange exchange,
        MarketType marketType,
        String symbol
    );
}
