package wcwdfu.weasel.batch.binance.daily.preparation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolLifecycleEventCandidate;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent;
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType;
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolLifecycleEventRepository;
import wcwdfu.weasel.market.symbol.domain.MarketSymbol;
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository;

@Service
@RequiredArgsConstructor
public class DailySymbolLifecycleEventRecorder {

    private final DailyMarketDataSymbolLifecycleEventRepository eventRepository;
    private final MarketSymbolRepository symbolRepository;

    @Transactional
    public void record(DailyMarketDataRun run, List<BinanceSymbolLifecycleEventCandidate> candidates) {
        if (candidates.isEmpty()) return;
        List<Long> symbolIds = candidates.stream()
            .map(BinanceSymbolLifecycleEventCandidate::symbolId)
            .distinct()
            .toList();
        Map<Long, MarketSymbol> symbolsById = symbolRepository
            .findAllById(symbolIds)
            .stream()
            .collect(Collectors.toMap(MarketSymbol::getId, Function.identity()));
        Set<EventKey> existingKeys = eventRepository
            .findAllByDailyRunIdAndMarketSymbolIdIn(run.getId(), symbolIds)
            .stream()
            .map(event -> new EventKey(event.getMarketSymbol().getId(), event.getEventType()))
            .collect(Collectors.toCollection(HashSet::new));
        List<DailyMarketDataSymbolLifecycleEvent> events = new ArrayList<>();
        for (BinanceSymbolLifecycleEventCandidate candidate : candidates) {
            MarketSymbol symbol = symbolsById.get(candidate.symbolId());
            if (symbol == null) {
                throw new IllegalStateException("Lifecycle event symbol not found. symbolId=" + candidate.symbolId());
            }
            EventKey key = new EventKey(symbol.getId(), candidate.eventType());
            if (!existingKeys.add(key)) continue;
            events.add(new DailyMarketDataSymbolLifecycleEvent(
                candidate.eventType(),
                run,
                symbol,
                candidate.occurredAt(),
                candidate.reasonCode()
            ));
        }
        if (!events.isEmpty()) eventRepository.saveAll(events);
    }

    private record EventKey(
        Long symbolId,
        DailyMarketDataSymbolLifecycleEventType eventType
    ) {
    }
}
