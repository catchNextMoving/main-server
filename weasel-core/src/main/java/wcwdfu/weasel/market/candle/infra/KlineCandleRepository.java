package wcwdfu.weasel.market.candle.infra;

import java.time.Instant;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.market.candle.domain.KlineCandle;
import wcwdfu.weasel.market.candle.domain.KlineCandleId;

public interface KlineCandleRepository extends JpaRepository<KlineCandle, KlineCandleId> {

    List<KlineCandle> findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeBetweenOrderByIdOpenTimeAsc(
        Long marketSymbolId,
        String interval,
        Instant openTimeFrom,
        Instant openTimeTo
    );

    List<KlineCandle> findByIdMarketSymbolIdAndIdIntervalAndIdOpenTimeLessThanEqualOrderByIdOpenTimeDesc(
        Long marketSymbolId,
        String interval,
        Instant openTimeTo,
        Pageable pageable
    );
}
