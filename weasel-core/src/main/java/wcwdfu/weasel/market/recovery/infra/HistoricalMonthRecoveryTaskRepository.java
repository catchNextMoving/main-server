package wcwdfu.weasel.market.recovery.infra;

import jakarta.persistence.LockModeType;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.market.recovery.domain.HistoricalMonthRecoveryTask;

public interface HistoricalMonthRecoveryTaskRepository
    extends JpaRepository<HistoricalMonthRecoveryTask, Long> {

    Optional<HistoricalMonthRecoveryTask> findByMarketSymbolIdAndTargetMonth(
        Long marketSymbolId,
        LocalDate targetMonth
    );

    @EntityGraph(attributePaths = "marketSymbol")
    List<HistoricalMonthRecoveryTask> findAllByTargetMonthOrderByIdAsc(LocalDate targetMonth);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select task from HistoricalMonthRecoveryTask task join fetch task.marketSymbol where task.id = :id")
    Optional<HistoricalMonthRecoveryTask> findByIdForUpdate(@Param("id") Long id);
}
