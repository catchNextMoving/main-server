package wcwdfu.weasel.market.collection.infra

import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType
import java.time.LocalDate

interface DailyMarketDataSymbolLifecycleEventRepository

    : JpaRepository<DailyMarketDataSymbolLifecycleEvent, Long> {
    @EntityGraph(attributePaths = ["marketSymbol"])
    fun findAllByDailyRunIdAndMarketSymbolIdIn(
        dailyRunId: Long?,
        marketSymbolIds: MutableList<Long>
    ): MutableList<DailyMarketDataSymbolLifecycleEvent>

    @EntityGraph(attributePaths = ["dailyRun", "marketSymbol"])
    @Query(
        """select event
from DailyMarketDataSymbolLifecycleEvent event
where event.targetDay = :targetDay
  and (:eventType is null or event.eventType = :eventType)
order by event.occurredAt desc, event.id desc"""
    )
    fun findAdminEvents(
        @Param("targetDay") targetDay: LocalDate?,
        @Param("eventType") eventType: DailyMarketDataSymbolLifecycleEventType?,
        pageable: Pageable?
    ): Page<DailyMarketDataSymbolLifecycleEvent>

    @EntityGraph(attributePaths = ["dailyRun", "marketSymbol"])
    @Query(
        """select event
from DailyMarketDataSymbolLifecycleEvent event
where :eventType is null or event.eventType = :eventType
order by event.occurredAt desc, event.id desc"""
    )
    fun findAllAdminEvents(
        @Param("eventType") eventType: DailyMarketDataSymbolLifecycleEventType?,
        pageable: Pageable?
    ): Page<DailyMarketDataSymbolLifecycleEvent>

    @Query(
        """select event.eventType as eventType, count(event) as count
from DailyMarketDataSymbolLifecycleEvent event
where event.targetDay = :targetDay
group by event.eventType"""
    )
    fun countByTargetDay(@Param("targetDay") targetDay: LocalDate?): MutableList<EventTypeCount>

    @Query(
        """select event.eventType as eventType, count(event) as count
from DailyMarketDataSymbolLifecycleEvent event
group by event.eventType"""
    )
    fun countAllByEventType(): MutableList<EventTypeCount>

    interface EventTypeCount {
        val eventType: DailyMarketDataSymbolLifecycleEventType?

        val count: Long
    }
}
