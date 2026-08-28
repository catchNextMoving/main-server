package wcwdfu.weasel.market.collection.infra;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus;

public interface DailyMarketDataBatchExecutionRepository
    extends JpaRepository<DailyMarketDataBatchExecution, Long> {

    Optional<DailyMarketDataBatchExecution> findBySpringBatchExecutionId(Long springBatchExecutionId);

    Page<DailyMarketDataBatchExecution> findAllByOrderByStartedAtDescIdDesc(Pageable pageable);

    Optional<DailyMarketDataBatchExecution> findFirstByStatusInAndVisibleUntilAfterOrderByStartedAtDescIdDesc(
        Collection<DailyMarketDataBatchExecutionStatus> statuses,
        Instant now
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select execution from DailyMarketDataBatchExecution execution where execution.status in :statuses")
    List<DailyMarketDataBatchExecution> findAllActiveForUpdate(
        @Param("statuses") Collection<DailyMarketDataBatchExecutionStatus> statuses
    );

    Page<DailyMarketDataBatchExecution> findAllByStartedAtGreaterThanEqualAndStartedAtLessThanOrderByStartedAtDescIdDesc(
        Instant startedAt,
        Instant endedAt,
        Pageable pageable
    );
}
