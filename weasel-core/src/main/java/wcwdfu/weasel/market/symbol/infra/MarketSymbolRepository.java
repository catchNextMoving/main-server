package wcwdfu.weasel.market.symbol.infra;

import java.util.Optional;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;

public interface MarketSymbolRepository extends JpaRepository<MarketSymbol, Long> {

    Optional<MarketSymbol> findByListingId(String listingId);

    Optional<MarketSymbol> findByExchangeAndMarketTypeAndSymbol(
        String exchange,
        String marketType,
        String symbol
    );

    List<MarketSymbol> findAllByOrderByAssetClassAscExchangeAscMarketTypeAscSymbolAsc();
}
