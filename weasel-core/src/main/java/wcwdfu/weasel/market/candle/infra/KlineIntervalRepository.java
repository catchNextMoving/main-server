package wcwdfu.weasel.market.candle.infra;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.market.candle.domain.KlineInterval;

public interface KlineIntervalRepository extends JpaRepository<KlineInterval, String> {

    List<KlineInterval> findByCodeInAndEnabledTrue(Collection<String> codes);

    List<KlineInterval> findByEnabledTrueOrderByDurationMinutesAsc();
}
