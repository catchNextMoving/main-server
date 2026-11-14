package wcwdfu.weasel.market.collection.infra

import java.util.Optional

import jakarta.persistence.LockModeType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolRun
import java.util.*

interface DailyMarketDataSymbolRunRepository : JpaRepository<DailyMarketDataSymbolRun, Long> {
    @EntityGraph(attributePaths = ["dailyRun", "marketSymbol"])
    @Query(
        """select symbolRun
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
  symbol.symbol"""
    )
    fun searchAdminRuns(
        @Param("runId") runId: Long?,
        @Param("status") status: DailyMarketDataRunStatus?,
        @Param("statusGroup") statusGroup: String?,
        @Param("marketType") marketType: String?,
        @Param("query") query: String?,
        pageable: Pageable?
    ): Page<DailyMarketDataSymbolRun>

    @Query(
        """select symbolRun.status as status, count(symbolRun) as count
from DailyMarketDataSymbolRun symbolRun
where symbolRun.dailyRun.id = :runId
group by symbolRun.status"""
    )
    fun countStatusesByDailyRunId(@Param("runId") runId: Long?): MutableList<StatusCount>

    @EntityGraph(attributePaths = ["dailyRun", "marketSymbol"])
    fun findAllByDailyRunIdOrderByIdAsc(dailyRunId: Long?): MutableList<DailyMarketDataSymbolRun>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select symbolRun from DailyMarketDataSymbolRun symbolRun where symbolRun.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long?): Optional<DailyMarketDataSymbolRun>

    interface StatusCount {
        val status: DailyMarketDataRunStatus?

        val count: Long
    }
}
