package wcwdfu.weasel.market.collection.infra

import java.util.Optional

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget
import java.time.LocalDate
import java.util.*

interface DailyMarketDataBatchExecutionTargetRepository

    : JpaRepository<DailyMarketDataBatchExecutionTarget, Long> {
    fun findAllByBatchExecutionIdOrderByTargetDayAsc(batchExecutionId: Long?): MutableList<DailyMarketDataBatchExecutionTarget>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """select target
from DailyMarketDataBatchExecutionTarget target
where target.batchExecution.id = :batchExecutionId
  and target.targetDay = :targetDay"""
    )
    fun findByExecutionAndTargetDayForUpdate(
        @Param("batchExecutionId") batchExecutionId: Long?,
        @Param("targetDay") targetDay: LocalDate?
    ): Optional<DailyMarketDataBatchExecutionTarget>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        """select target
from DailyMarketDataBatchExecutionTarget target
where target.batchExecution.id = :batchExecutionId
  and target.status = 'PROCESSING_TARGET'"""
    )
    fun findAllProcessingByBatchExecutionIdForUpdate(
        @Param("batchExecutionId") batchExecutionId: Long?
    ): MutableList<DailyMarketDataBatchExecutionTarget>

    fun findAllByBatchExecutionIdInOrderByTargetDayAsc(
        batchExecutionIds: MutableCollection<Long>?
    ): MutableList<DailyMarketDataBatchExecutionTarget>

    @Query(
        value = """select distinct on (target.daily_run_id)
    target.daily_run_id as "runId",
    target.duration_ms as "durationMs"
from daily_market_data_batch_execution_target target
join daily_market_data_batch_execution execution
  on execution.id = target.batch_execution_id
where target.daily_run_id in (:runIds)
order by
    target.daily_run_id,
    execution.started_at desc,
    execution.id desc,
    target.id desc""", nativeQuery = true
    )
    fun findLatestRunTargetDurations(@Param("runIds") runIds: MutableCollection<Long>?): MutableList<LatestRunTargetDuration>

    interface LatestRunTargetDuration {
        val runId: Long?

        val durationMs: Long?
    }
}
