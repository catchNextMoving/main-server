package wcwdfu.weasel.market.candle.infra;

import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.market.candle.domain.KlineInterval;

public interface KlineIntervalRepository extends JpaRepository<KlineInterval, String> {
}
