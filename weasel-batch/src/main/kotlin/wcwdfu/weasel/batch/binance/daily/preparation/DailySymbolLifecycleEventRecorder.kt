package wcwdfu.weasel.batch.binance.daily.preparation

import java.util.HashSet

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.batch.binance.catalog.persistence.BinanceSymbolLifecycleEventCandidate
import wcwdfu.weasel.market.collection.domain.DailyMarketDataRun
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEvent
import wcwdfu.weasel.market.collection.domain.DailyMarketDataSymbolLifecycleEventType
import wcwdfu.weasel.market.collection.infra.DailyMarketDataSymbolLifecycleEventRepository
import wcwdfu.weasel.market.symbol.domain.MarketSymbol
import wcwdfu.weasel.market.symbol.infra.MarketSymbolRepository
import java.util.function.Function
import java.util.function.Supplier
import java.util.stream.Collectors

@Service
class DailySymbolLifecycleEventRecorder(
    private val eventRepository: DailyMarketDataSymbolLifecycleEventRepository,
    private val symbolRepository: MarketSymbolRepository
) {

    @Transactional
    fun record(run: DailyMarketDataRun, candidates: MutableList<BinanceSymbolLifecycleEventCandidate>) {
        if (candidates.isEmpty()) return
        val symbolIds = candidates.stream()
            .map<Long>(BinanceSymbolLifecycleEventCandidate::symbolId)
            .distinct()
            .toList()
        val symbolsById = symbolRepository
            .findAllById(symbolIds)
            .stream()
            .collect(
                Collectors.toMap(
                    Function { obj: MarketSymbol -> obj.id },
                    Function.identity<MarketSymbol?>()
                )
            )
        val existingKeys: MutableSet<EventKey> = eventRepository
            .findAllByDailyRunIdAndMarketSymbolIdIn(run.id, symbolIds)
            .stream()
            .map<EventKey> { event: DailyMarketDataSymbolLifecycleEvent ->
                EventKey(
                    event.marketSymbol!!.id,
                    event.eventType
                )
            }
            .collect(Collectors.toCollection(Supplier { HashSet() }))
        val events: MutableList<DailyMarketDataSymbolLifecycleEvent> =
            ArrayList<DailyMarketDataSymbolLifecycleEvent>()
        for (candidate in candidates) {
            val symbol = symbolsById[candidate.symbolId]
            checkNotNull(symbol) { "Lifecycle event symbol not found. symbolId=" + candidate.symbolId }
            val key = EventKey(symbol.id, candidate.eventType)
            if (!existingKeys.add(key)) continue
            events.add(
                DailyMarketDataSymbolLifecycleEvent(
                    candidate.eventType!!,
                    run,
                    symbol,
                    candidate.occurredAt!!,
                    candidate.reasonCode
                )
            )
        }
        if (!events.isEmpty()) eventRepository.saveAll<DailyMarketDataSymbolLifecycleEvent>(events)
    }

    @kotlin.jvm.JvmRecord
    private data class EventKey(
        val symbolId: Long?,
        val eventType: DailyMarketDataSymbolLifecycleEventType?
    )
}
