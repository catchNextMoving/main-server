package wcwdfu.weasel.market.collection.infra

import java.util.Optional

import jakarta.persistence.LockModeType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRunStatus
import java.time.LocalDate
import java.util.*

interface DailyMarketDataRunRepository : JpaRepository<DailyMarketDataRun, Long> {
    fun findAllByOrderByTargetDayDescIdDesc(pageable: Pageable?): Page<DailyMarketDataRun>

    fun findAllByStatusOrderByTargetDayDescIdDesc(
        status: DailyMarketDataRunStatus?,
        pageable: Pageable?
    ): Page<DailyMarketDataRun>

    fun findAllByTargetDayOrderByTargetDayDescIdDesc(
        targetDay: LocalDate?,
        pageable: Pageable?
    ): Page<DailyMarketDataRun>

    fun findAllByTargetDayAndStatusOrderByTargetDayDescIdDesc(
        targetDay: LocalDate?,
        status: DailyMarketDataRunStatus?,
        pageable: Pageable?
    ): Page<DailyMarketDataRun>

    fun findByTargetDayAndScopeKey(targetDay: LocalDate?, scopeKey: String?): Optional<DailyMarketDataRun>

    fun findAllByTargetDayInAndScopeKey(
        targetDays: MutableCollection<LocalDate>?,
        scopeKey: String?
    ): MutableList<DailyMarketDataRun>

    @Query(
        """select run
from DailyMarketDataRun run
where run.scopeKey = :scopeKey
  and run.targetDay <= :targetDay
  and run.status <> :completedStatus
order by run.targetDay asc"""
    )
    fun findIncompleteRuns(
        @Param("scopeKey") scopeKey: String?,
        @Param("targetDay") targetDay: LocalDate?,
        @Param("completedStatus") completedStatus: DailyMarketDataRunStatus?
    ): MutableList<DailyMarketDataRun>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select run from DailyMarketDataRun run where run.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long?): Optional<DailyMarketDataRun>
}
