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
import wcwdfu.weasel.market.collection.domain.DailyMarketDataBatchExecutionTarget;

public interface DailyMarketDataBatchExecutionTargetRepository
    extends JpaRepository<DailyMarketDataBatchExecutionTarget, Long> {

    List<DailyMarketDataBatchExecutionTarget> findAllByBatchExecutionIdOrderByTargetDayAsc(Long batchExecutionId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select target
        from DailyMarketDataBatchExecutionTarget target
        where target.batchExecution.id = :batchExecutionId
          and target.targetDay = :targetDay
        """)
    Optional<DailyMarketDataBatchExecutionTarget> findByExecutionAndTargetDayForUpdate(
        @Param("batchExecutionId") Long batchExecutionId,
        @Param("targetDay") LocalDate targetDay
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
        select target
        from DailyMarketDataBatchExecutionTarget target
        where target.batchExecution.id = :batchExecutionId
          and target.status = 'PROCESSING_TARGET'
        """)
    List<DailyMarketDataBatchExecutionTarget> findAllProcessingByBatchExecutionIdForUpdate(
        @Param("batchExecutionId") Long batchExecutionId
    );

    List<DailyMarketDataBatchExecutionTarget> findAllByBatchExecutionIdInOrderByTargetDayAsc(
        Collection<Long> batchExecutionIds
    );

    @Query(value = """
        select distinct on (target.daily_run_id)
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
            target.id desc
        """, nativeQuery = true)
    List<LatestRunTargetDuration> findLatestRunTargetDurations(@Param("runIds") Collection<Long> runIds);

    interface LatestRunTargetDuration {

        Long getRunId();

        Long getDurationMs();
    }
}
