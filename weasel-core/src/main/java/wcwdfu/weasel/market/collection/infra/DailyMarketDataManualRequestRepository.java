package wcwdfu.weasel.market.collection.infra;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataManualRequest;

public interface DailyMarketDataManualRequestRepository
    extends JpaRepository<DailyMarketDataManualRequest, Long> {

    Page<DailyMarketDataManualRequest> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);
}
