package wcwdfu.weasel.market.collection.infra;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;

public interface DailyMarketDataSymbolRunRepository extends JpaRepository<DailyMarketDataSymbolRun, Long> {

    @EntityGraph(attributePaths = {"dailyRun", "marketSymbol"})
    List<DailyMarketDataSymbolRun> findAllByDailyRunIdOrderByIdAsc(Long dailyRunId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select symbolRun from DailyMarketDataSymbolRun symbolRun where symbolRun.id = :id")
    Optional<DailyMarketDataSymbolRun> findByIdForUpdate(@Param("id") Long id);
}
