package wcwdfu.weasel.admin.batch.service

import java.util.EnumMap
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventItem
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventPage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventSummary
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleItem
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecyclePage
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleSummary

import org.springframework.data.domain.Page
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.*
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolLifecycleEventRepository
import wcwdfu.weasel.market.symbol.infra.AdminMarketSymbolLifecycleRepository
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.*

@Service
class AdminSymbolLifecycleQueryService(
    private val lifecycleRepository: AdminMarketSymbolLifecycleRepository,
    private val eventRepository: DailyMarketDataSymbolLifecycleEventRepository,
    private val clock: Clock
) {
    @Transactional(readOnly = true)
    fun lifecycleSummary(assetClass: String?, exchange: String?): SymbolLifecycleSummary {
        val asOf = Instant.now(clock)
        val counts = lifecycleRepository.countCurrentByCategory(
            AdminBatchQuerySupport.requiredLowercase("assetClass", assetClass),
            AdminBatchQuerySupport.requiredUppercase("exchange", exchange)
        )
        return SymbolLifecycleSummary(
            asOf,
            OBSERVATION_ZONE.getId(),
            counts.activeSymbolCount,
            counts.notTradingSymbolCount,
            counts.unsupportedCandidateCount,
            counts.unsupportedCompletedCount
        )
    }

    @Transactional(readOnly = true)
    fun lifecycle(
        assetClass: String?,
        exchange: String?,
        category: AdminSymbolLifecycleCategory,
        page: Int,
        size: Int
    ): SymbolLifecyclePage {
        if (category == null) throw AdminBatchQuerySupport.invalidRequest("category는 필수입니다.")
        val asOf = Instant.now(clock)
        val result: Page<AdminMarketSymbolLifecycleRepository.LifecycleItem> = lifecycleRepository.findCurrent(
            AdminBatchQuerySupport.requiredLowercase("assetClass", assetClass),
            AdminBatchQuerySupport.requiredUppercase("exchange", exchange),
            category.name,
            AdminBatchQuerySupport.pageRequest(page, size)
        )
        return SymbolLifecyclePage(
            asOf,
            OBSERVATION_ZONE.getId(),
            category.name,
            result.getContent().stream()
                .map<SymbolLifecycleItem> { item: AdminMarketSymbolLifecycleRepository.LifecycleItem? ->
                    this.lifecycleItem(item!!)
                }.toList(),
            AdminBatchQuerySupport.pagination(result, page, size)
        )
    }

    @Transactional(readOnly = true)
    fun lifecycleEventSummary(targetDay: LocalDate?): SymbolLifecycleEventSummary {
        val counts: MutableMap<DailyMarketDataSymbolLifecycleEventType, Long> =
            EnumMap<DailyMarketDataSymbolLifecycleEventType, Long>(DailyMarketDataSymbolLifecycleEventType::class.java)
        for (type in DailyMarketDataSymbolLifecycleEventType.entries) counts.put(type, 0L)
        val storedCounts = if (targetDay == null)
            eventRepository.countAllByEventType()
        else
            eventRepository.countByTargetDay(targetDay)
        for (count in storedCounts) counts.put(count.eventType!!, count.count)
        return SymbolLifecycleEventSummary(
            targetDay,
            counts.get(DailyMarketDataSymbolLifecycleEventType.NEW)!!,
            counts.get(DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED)!!
        )
    }

    @Transactional(readOnly = true)
    fun lifecycleEvents(
        targetDay: LocalDate?,
        eventType: AdminSymbolLifecycleEventType,
        page: Int,
        size: Int
    ): SymbolLifecycleEventPage {
        if (eventType == null) throw AdminBatchQuerySupport.invalidRequest("eventType은 필수입니다.")
        val concreteType = eventType.toDomainType()
        val result: Page<DailyMarketDataSymbolLifecycleEvent> = if (targetDay == null)
            eventRepository.findAllAdminEvents(concreteType, AdminBatchQuerySupport.pageRequest(page, size))
        else
            eventRepository.findAdminEvents(targetDay, concreteType, AdminBatchQuerySupport.pageRequest(page, size))
        return SymbolLifecycleEventPage(
            targetDay,
            eventType.name,
            result.getContent().stream()
                .map<SymbolLifecycleEventItem> { event: DailyMarketDataSymbolLifecycleEvent -> this.eventItem(event) }
                .toList(),
            AdminBatchQuerySupport.pagination(result, page, size)
        )
    }

    private fun lifecycleItem(item: AdminMarketSymbolLifecycleRepository.LifecycleItem): SymbolLifecycleItem {
        val category = AdminSymbolLifecycleCategory.valueOf(item.lifecycleCategory!!)
        return SymbolLifecycleItem(
            item.symbolId,
            category.name,
            item.exchange,
            item.marketType,
            item.symbol,
            item.displayName,
            item.status,
            item.providerStatus,
            item.missingObservationCount,
            item.lastMissingObservationDate,
            item.firstSeenAt,
            item.lastSeenAt,
            item.statusObservedAt,
            when (category) {
                AdminSymbolLifecycleCategory.ACTIVE -> AdminSymbolLifecycleReasonCode.ACTIVE.name
                AdminSymbolLifecycleCategory.NOT_TRADING -> AdminSymbolLifecycleReasonCode.PROVIDER_NOT_TRADING.name
                AdminSymbolLifecycleCategory.UNSUPPORTED_CANDIDATE -> AdminSymbolLifecycleReasonCode.MISSING_FROM_EXCHANGE_INFO_CANDIDATE.name
                AdminSymbolLifecycleCategory.UNSUPPORTED_COMPLETED -> if ("MISSING_FROM_EXCHANGE_INFO" == item.providerStatus)
                    AdminSymbolLifecycleReasonCode.MISSING_FROM_EXCHANGE_INFO_CONFIRMED.name
                else
                    AdminSymbolLifecycleReasonCode.PROVIDER_STATUS_DELISTED.name

                AdminSymbolLifecycleCategory.ALL -> throw IllegalStateException("ALL query returned a non-concrete category.")
            }
        )
    }

    private fun eventItem(event: DailyMarketDataSymbolLifecycleEvent): SymbolLifecycleEventItem {
        val symbol = event.marketSymbol
        return SymbolLifecycleEventItem(
            event.id,
            event.eventType!!.name,
            event.targetDay,
            event.dailyRun!!.id,
            symbol!!.id,
            symbol.exchangeCode,
            symbol.marketTypeCode,
            symbol.symbol,
            symbol.displayName,
            event.occurredAt,
            if (event.reasonCode == null) null else event.reasonCode!!.name
        )
    }

    companion object { private val OBSERVATION_ZONE: ZoneId = ZoneId.of("Asia/Seoul") }
}
