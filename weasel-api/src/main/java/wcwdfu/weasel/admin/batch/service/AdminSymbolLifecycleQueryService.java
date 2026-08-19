package wcwdfu.weasel.admin.batch.service;

import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.invalidRequest;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.pageRequest;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.pagination;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.requiredLowercase;
import static wcwdfu.weasel.admin.batch.service.AdminBatchQuerySupport.requiredUppercase;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventItem;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventPage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleEventSummary;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleItem;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecyclePage;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.SymbolLifecycleSummary;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolLifecycleEventRepository;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.infra.AdminMarketSymbolLifecycleRepository;

@Service
public class AdminSymbolLifecycleQueryService {

    private static final ZoneId OBSERVATION_ZONE = ZoneId.of("Asia/Seoul");

    private final AdminMarketSymbolLifecycleRepository lifecycleRepository;
    private final DailyMarketDataSymbolLifecycleEventRepository eventRepository;
    private final Clock clock;

    public AdminSymbolLifecycleQueryService(
        AdminMarketSymbolLifecycleRepository lifecycleRepository,
        DailyMarketDataSymbolLifecycleEventRepository eventRepository,
        Clock clock
    ) {
        this.lifecycleRepository = lifecycleRepository;
        this.eventRepository = eventRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public SymbolLifecycleSummary lifecycleSummary(String assetClass, String exchange) {
        Instant asOf = Instant.now(clock);
        AdminMarketSymbolLifecycleRepository.LifecycleCounts counts = lifecycleRepository.countCurrentByCategory(
            requiredLowercase("assetClass", assetClass),
            requiredUppercase("exchange", exchange)
        );
        return new SymbolLifecycleSummary(
            asOf,
            OBSERVATION_ZONE.getId(),
            counts.activeSymbolCount(),
            counts.notTradingSymbolCount(),
            counts.unsupportedCandidateCount(),
            counts.unsupportedCompletedCount()
        );
    }

    @Transactional(readOnly = true)
    public SymbolLifecyclePage lifecycle(
        String assetClass,
        String exchange,
        AdminSymbolLifecycleCategory category,
        int page,
        int size
    ) {
        if (category == null) throw invalidRequest("category는 필수입니다.");
        Instant asOf = Instant.now(clock);
        Page<AdminMarketSymbolLifecycleRepository.LifecycleItem> result = lifecycleRepository.findCurrent(
            requiredLowercase("assetClass", assetClass),
            requiredUppercase("exchange", exchange),
            category.name(),
            pageRequest(page, size)
        );
        return new SymbolLifecyclePage(
            asOf,
            OBSERVATION_ZONE.getId(),
            category.name(),
            result.getContent().stream().map(this::lifecycleItem).toList(),
            pagination(result, page, size)
        );
    }

    @Transactional(readOnly = true)
    public SymbolLifecycleEventSummary lifecycleEventSummary(LocalDate targetDay) {
        Map<DailyMarketDataSymbolLifecycleEventType, Long> counts =
            new EnumMap<>(DailyMarketDataSymbolLifecycleEventType.class);
        for (DailyMarketDataSymbolLifecycleEventType type : DailyMarketDataSymbolLifecycleEventType.values()) {
            counts.put(type, 0L);
        }
        List<DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount> storedCounts = targetDay == null
            ? eventRepository.countAllByEventType()
            : eventRepository.countByTargetDay(targetDay);
        for (DailyMarketDataSymbolLifecycleEventRepository.EventTypeCount count : storedCounts) {
            counts.put(count.getEventType(), count.getCount());
        }
        return new SymbolLifecycleEventSummary(
            targetDay,
            counts.get(DailyMarketDataSymbolLifecycleEventType.NEW),
            counts.get(DailyMarketDataSymbolLifecycleEventType.UNSUPPORTED_COMPLETED)
        );
    }

    @Transactional(readOnly = true)
    public SymbolLifecycleEventPage lifecycleEvents(
        LocalDate targetDay,
        AdminSymbolLifecycleEventType eventType,
        int page,
        int size
    ) {
        if (eventType == null) throw invalidRequest("eventType은 필수입니다.");
        DailyMarketDataSymbolLifecycleEventType concreteType = eventType.toDomainType();
        Page<DailyMarketDataSymbolLifecycleEvent> result = targetDay == null
            ? eventRepository.findAllAdminEvents(concreteType, pageRequest(page, size))
            : eventRepository.findAdminEvents(targetDay, concreteType, pageRequest(page, size));
        return new SymbolLifecycleEventPage(
            targetDay,
            eventType.name(),
            result.getContent().stream().map(this::eventItem).toList(),
            pagination(result, page, size)
        );
    }

    private SymbolLifecycleItem lifecycleItem(AdminMarketSymbolLifecycleRepository.LifecycleItem item) {
        AdminSymbolLifecycleCategory category = AdminSymbolLifecycleCategory.valueOf(item.lifecycleCategory());
        return new SymbolLifecycleItem(
            item.symbolId(),
            category.name(),
            item.exchange(),
            item.marketType(),
            item.symbol(),
            item.displayName(),
            item.status(),
            item.providerStatus(),
            item.missingObservationCount(),
            item.lastMissingObservationDate(),
            item.firstSeenAt(),
            item.lastSeenAt(),
            item.statusObservedAt(),
            switch (category) {
                case ACTIVE -> AdminSymbolLifecycleReasonCode.ACTIVE.name();
                case NOT_TRADING -> AdminSymbolLifecycleReasonCode.PROVIDER_NOT_TRADING.name();
                case UNSUPPORTED_CANDIDATE ->
                    AdminSymbolLifecycleReasonCode.MISSING_FROM_EXCHANGE_INFO_CANDIDATE.name();
                case UNSUPPORTED_COMPLETED ->
                    "MISSING_FROM_EXCHANGE_INFO".equals(item.providerStatus())
                        ? AdminSymbolLifecycleReasonCode.MISSING_FROM_EXCHANGE_INFO_CONFIRMED.name()
                        : AdminSymbolLifecycleReasonCode.PROVIDER_STATUS_DELISTED.name();
                case ALL -> throw new IllegalStateException("ALL query returned a non-concrete category.");
            }
        );
    }

    private SymbolLifecycleEventItem eventItem(DailyMarketDataSymbolLifecycleEvent event) {
        MarketSymbol symbol = event.getMarketSymbol();
        return new SymbolLifecycleEventItem(
            event.getId(),
            event.getEventType().name(),
            event.getTargetDay(),
            event.getDailyRun().getId(),
            symbol.getId(),
            symbol.getExchangeCode(),
            symbol.getMarketTypeCode(),
            symbol.getSymbol(),
            symbol.getDisplayName(),
            event.getOccurredAt(),
            event.getReasonCode() == null ? null : event.getReasonCode().name()
        );
    }

}
