package wcwdfu.weasel.market.collection.infra

import java.util.Optional

import jakarta.persistence.LockModeType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecution
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionStatus
import java.time.Instant
import java.util.*

interface DailyMarketDataBatchExecutionRepository

    : JpaRepository<DailyMarketDataBatchExecution, Long> {
    fun findBySpringBatchExecutionId(springBatchExecutionId: Long?): Optional<DailyMarketDataBatchExecution>

    fun findAllByOrderByStartedAtDescIdDesc(pageable: Pageable?): Page<DailyMarketDataBatchExecution>

    fun findFirstByStatusInAndVisibleUntilAfterOrderByStartedAtDescIdDesc(
        statuses: MutableCollection<DailyMarketDataBatchExecutionStatus>?,
        now: Instant?
    ): Optional<DailyMarketDataBatchExecution>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select execution from DailyMarketDataBatchExecution execution where execution.status in :statuses")
    fun findAllActiveForUpdate(
        @Param("statuses") statuses: MutableCollection<DailyMarketDataBatchExecutionStatus>?
    ): MutableList<DailyMarketDataBatchExecution>

    fun findAllByStartedAtGreaterThanEqualAndStartedAtLessThanOrderByStartedAtDescIdDesc(
        startedAt: Instant?,
        endedAt: Instant?,
        pageable: Pageable?
    ): Page<DailyMarketDataBatchExecution>
}
