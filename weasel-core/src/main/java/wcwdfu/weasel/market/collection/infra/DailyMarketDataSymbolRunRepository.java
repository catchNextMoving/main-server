package wcwdfu.weasel.market.collection.infra;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus;

public interface DailyMarketDataSymbolRunRepository extends JpaRepository<DailyMarketDataSymbolRun, Long> {

    @EntityGraph(attributePaths = {"dailyRun", "marketSymbol"})
    @Query("""
        select symbolRun
        from DailyMarketDataSymbolRun symbolRun
        join symbolRun.marketSymbol symbol
        where symbolRun.dailyRun.id = :runId
          and (:status is null or symbolRun.status = :status)
          and (:statusGroup is null or (
              :statusGroup = 'UNFINISHED'
              and symbolRun.status <> wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus.COMPLETED
          ))
          and (:marketType is null or symbol.marketType = :marketType)
          and lower(symbol.symbol) like concat('%', lower(:query), '%')
        order by
          case symbolRun.status
            when wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus.RETRY_EXHAUSTED then 0
            when wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus.FAILED then 1
            when wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus.STALE then 2
            when wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus.SOURCE_NOT_READY then 3
            else 4
          end,
          symbol.marketType,
          symbol.symbol
        """)
    Page<DailyMarketDataSymbolRun> searchAdminRuns(
        @Param("runId") Long runId,
        @Param("status") DailyMarketDataRunStatus status,
        @Param("statusGroup") String statusGroup,
        @Param("marketType") String marketType,
        @Param("query") String query,
        Pageable pageable
    );

    @Query("""
        select symbolRun.status as status, count(symbolRun) as count
        from DailyMarketDataSymbolRun symbolRun
        where symbolRun.dailyRun.id = :runId
        group by symbolRun.status
        """)
    List<StatusCount> countStatusesByDailyRunId(@Param("runId") Long runId);

    @EntityGraph(attributePaths = {"dailyRun", "marketSymbol"})
    List<DailyMarketDataSymbolRun> findAllByDailyRunIdOrderByIdAsc(Long dailyRunId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select symbolRun from DailyMarketDataSymbolRun symbolRun where symbolRun.id = :id")
    Optional<DailyMarketDataSymbolRun> findByIdForUpdate(@Param("id") Long id);

    interface StatusCount {

        DailyMarketDataRunStatus getStatus();

        long getCount();
    }
}
