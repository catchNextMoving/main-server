package wcwdfu.weasel.market.collection.infra;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType;

public interface DailyMarketDataSymbolLifecycleEventRepository
    extends JpaRepository<DailyMarketDataSymbolLifecycleEvent, Long> {

    @EntityGraph(attributePaths = {"marketSymbol"})
    List<DailyMarketDataSymbolLifecycleEvent> findAllByDailyRunIdAndMarketSymbolIdIn(
        Long dailyRunId,
        List<Long> marketSymbolIds
    );

    @EntityGraph(attributePaths = {"dailyRun", "marketSymbol"})
    @Query("""
        select event
        from DailyMarketDataSymbolLifecycleEvent event
        where event.targetDay = :targetDay
          and (:eventType is null or event.eventType = :eventType)
        order by event.occurredAt desc, event.id desc
        """)
    Page<DailyMarketDataSymbolLifecycleEvent> findAdminEvents(
        @Param("targetDay") LocalDate targetDay,
        @Param("eventType") DailyMarketDataSymbolLifecycleEventType eventType,
        Pageable pageable
    );

    @EntityGraph(attributePaths = {"dailyRun", "marketSymbol"})
    @Query("""
        select event
        from DailyMarketDataSymbolLifecycleEvent event
        where :eventType is null or event.eventType = :eventType
        order by event.occurredAt desc, event.id desc
        """)
    Page<DailyMarketDataSymbolLifecycleEvent> findAllAdminEvents(
        @Param("eventType") DailyMarketDataSymbolLifecycleEventType eventType,
        Pageable pageable
    );

    @Query("""
        select event.eventType as eventType, count(event) as count
        from DailyMarketDataSymbolLifecycleEvent event
        where event.targetDay = :targetDay
        group by event.eventType
        """)
    List<EventTypeCount> countByTargetDay(@Param("targetDay") LocalDate targetDay);

    @Query("""
        select event.eventType as eventType, count(event) as count
        from DailyMarketDataSymbolLifecycleEvent event
        group by event.eventType
        """)
    List<EventTypeCount> countAllByEventType();

    interface EventTypeCount {

        DailyMarketDataSymbolLifecycleEventType getEventType();

        long getCount();
    }
}
