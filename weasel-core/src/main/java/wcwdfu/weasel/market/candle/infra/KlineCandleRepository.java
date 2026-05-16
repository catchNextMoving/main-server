package wcwdfu.weasel.market.candle.infra;

import java.time.Instant;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.market.candle.domain.KlineCandle;
import wcwdfu.weasel.market.candle.domain.KlineCandleId;
import wcwdfu.weasel.market.symbol.domain.Exchange;
import wcwdfu.weasel.market.symbol.domain.MarketType;

public interface KlineCandleRepository extends JpaRepository<KlineCandle, KlineCandleId> {

    List<KlineCandle> findByIdExchangeAndIdMarketTypeAndIdSymbolAndIdIntervalAndIdOpenTimeBetweenOrderByIdOpenTimeAsc(
        Exchange exchange,
        MarketType marketType,
        String symbol,
        String interval,
        Instant openTimeFrom,
        Instant openTimeTo
    );
}
