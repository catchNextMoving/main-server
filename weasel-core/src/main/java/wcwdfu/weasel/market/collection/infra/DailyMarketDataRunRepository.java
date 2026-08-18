package wcwdfu.weasel.market.collection.infra;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;

public interface DailyMarketDataRunRepository extends JpaRepository<DailyMarketDataRun, Long> {

    Page<DailyMarketDataRun> findAllByOrderByTargetDayDescIdDesc(Pageable pageable);

    Page<DailyMarketDataRun> findAllByStatusOrderByTargetDayDescIdDesc(
        DailyMarketDataRunStatus status,
        Pageable pageable
    );

    Page<DailyMarketDataRun> findAllByTargetDayOrderByTargetDayDescIdDesc(
        LocalDate targetDay,
        Pageable pageable
    );

    Page<DailyMarketDataRun> findAllByTargetDayAndStatusOrderByTargetDayDescIdDesc(
        LocalDate targetDay,
        DailyMarketDataRunStatus status,
        Pageable pageable
    );

    Optional<DailyMarketDataRun> findByTargetDayAndScopeKey(LocalDate targetDay, String scopeKey);

    List<DailyMarketDataRun> findAllByTargetDayInAndScopeKey(Collection<LocalDate> targetDays, String scopeKey);

    @Query("""
        select run
        from DailyMarketDataRun run
        where run.scopeKey = :scopeKey
          and run.targetDay <= :targetDay
          and run.status <> :completedStatus
        order by run.targetDay asc
        """)
    List<DailyMarketDataRun> findIncompleteRuns(
        @Param("scopeKey") String scopeKey,
        @Param("targetDay") LocalDate targetDay,
        @Param("completedStatus") DailyMarketDataRunStatus completedStatus
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select run from DailyMarketDataRun run where run.id = :id")
    Optional<DailyMarketDataRun> findByIdForUpdate(@Param("id") Long id);
}
