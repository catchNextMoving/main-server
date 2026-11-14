package wcwdfu.weasel.market.recovery.infra

import java.util.Optional

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryTask
import java.time.LocalDate
import java.util.*

interface HistoricalMonthRecoveryTaskRepository

    : JpaRepository<HistoricalMonthRecoveryTask, Long> {
    fun findByMarketSymbolIdAndTargetMonth(
        marketSymbolId: Long?,
        targetMonth: LocalDate?
    ): Optional<HistoricalMonthRecoveryTask>

    @EntityGraph(attributePaths = ["marketSymbol"])
    fun findAllByTargetMonthOrderByIdAsc(targetMonth: LocalDate?): MutableList<HistoricalMonthRecoveryTask>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select task from HistoricalMonthRecoveryTask task join fetch task.marketSymbol where task.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long?): Optional<HistoricalMonthRecoveryTask>
}
