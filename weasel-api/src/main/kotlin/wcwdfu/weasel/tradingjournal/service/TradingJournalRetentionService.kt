package wcwdfu.weasel.tradingjournal.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EventDraft
import wcwdfu.weasel.tradingjournal.domain.TradingFill
import wcwdfu.weasel.tradingjournal.domain.TradingJournalFillRetentionPolicy
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EpisodeSnapshot
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.LedgerRecord
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.util.function.Function
import java.util.function.Supplier
import java.util.stream.Collectors

@Service
class TradingJournalRetentionService(
    private val repository: TradingJournalRepository,
    private val reconstructor: PositionEpisodeReconstructor,
    private val fillRetentionPolicy: TradingJournalFillRetentionPolicy,
    private val policyService: TradingJournalPolicyService
) {
    @Transactional
    fun applyAndRebuild(connectionId: Long, policy: JournalPolicy, now: Instant) {
        val userAccountId = repository.findConnectionOwnerId(connectionId)
        repository.lockUserAccount(userAccountId)
        repository.lockConnection(connectionId)
        val cutoff = policyService.cutoff(policy, now)
        val allFills = repository.findAllFills(connectionId)
        val allEpisodes = reconstructor.reconstruct(allFills)
        val importantSnapshots = repository.findEpisodeSnapshots(connectionId).stream()
            .filter(EpisodeSnapshot::important)
            .toList()
        val importantFillIds: MutableSet<Long> = importantSnapshots.stream()
            .flatMap<Long?> { snapshot: EpisodeSnapshot -> snapshot.fillIds!!.stream() }
            .collect(Collectors.toCollection(Supplier { LinkedHashSet() }))
        val importantFundingEvents = importantFundingEvents(
            allEpisodes, importantSnapshots, repository.findFundingEvents(connectionId)
        )
        importantFillIds.addAll(fundingDependencyFillIds(allEpisodes, importantFundingEvents))
        val importantFundingEventIds = importantFundingEvents.stream()
            .map<Long>(LedgerRecord::id)
            .toList()
        val retainedFillIds = fillRetentionPolicy.retainedFillIds(
            allEpisodes, cutoff!!, policy.maxFills, importantFillIds
        )
        repository.pruneFillsTo(connectionId, retainedFillIds!!)
        repository.pruneFinancialEvents(
            connectionId, cutoff, policy.maxLedgerEvents, importantFundingEventIds
        )

        val retainedFills = repository.findAllFills(connectionId)
        val retainedEpisodes = reconstructor.reconstruct(retainedFills)
        val fillById = retainedFills.stream()
            .collect(Collectors.toMap(TradingFill::id, Function { fill: TradingFill -> fill }))
        val funding = allocateFunding(
            retainedEpisodes, fillById, repository.findFundingEvents(connectionId)
        )
        repository.replaceEpisodes(connectionId, retainedEpisodes, funding)
        repository.rebuildSymbolSummary(connectionId)
    }

    private fun importantFundingEvents(
        episodes: MutableList<EpisodeDraft>,
        importantSnapshots: MutableList<EpisodeSnapshot>,
        fundingEvents: MutableList<LedgerRecord>
    ): MutableList<LedgerRecord> {
        val retained: MutableMap<Long, LedgerRecord> = LinkedHashMap<Long, LedgerRecord>()
        for (episode in episodes) {
            val important =
                importantSnapshots.stream().anyMatch { snapshot: EpisodeSnapshot -> matches(snapshot, episode) }
            if (!important) continue
            for (funding in fundingEvents) {
                val within = !funding.occurredAt!!.isBefore(episode.openedAt)
                        && (episode.closedAt == null || funding.occurredAt.isBefore(episode.closedAt))
                if (within && episode.symbol == funding.symbol) retained.put(funding.id, funding)
            }
        }
        return java.util.List.copyOf<LedgerRecord>(retained.values)
    }

    private fun matches(snapshot: EpisodeSnapshot, episode: EpisodeDraft): Boolean {
        if (snapshot.marketSymbolId != episode.marketSymbolId || (snapshot.positionKey != episode.positionKey) || (snapshot.direction != episode.direction)) return false
        return episode.events!!.stream().anyMatch { event: EventDraft -> snapshot.fillIds!!.contains(event.fillId) }
    }

    private fun fundingDependencyFillIds(
        episodes: MutableList<EpisodeDraft>,
        fundingEvents: MutableList<LedgerRecord>
    ): MutableSet<Long> {
        val retained: MutableSet<Long> = LinkedHashSet<Long>()
        for (funding in fundingEvents) {
            for (episode in episodes) {
                val active = !funding.occurredAt!!.isBefore(episode.openedAt)
                        && (episode.closedAt == null || funding.occurredAt.isBefore(episode.closedAt))
                if (!active || episode.symbol != funding.symbol) continue
                episode.events!!.forEach({ event: EventDraft -> retained.add(event.fillId) })
            }
        }
        return retained
    }

    private fun allocateFunding(
        episodes: MutableList<EpisodeDraft>,
        fillById: MutableMap<Long, TradingFill>,
        fundingEvents: MutableList<LedgerRecord>
    ): MutableMap<Int, BigDecimal> {
        val result: MutableMap<Int, BigDecimal> = HashMap<Int, BigDecimal>()
        for (funding in fundingEvents) {
            val active: MutableList<Int> = ArrayList<Int>()
            for (index in episodes.indices) {
                val episode = episodes.get(index)
                val within = !funding.occurredAt!!.isBefore(episode.openedAt)
                        && (episode.closedAt == null || funding.occurredAt.isBefore(episode.closedAt))
                if (within && episode.symbol == funding.symbol) active.add(index)
            }
            if (active.isEmpty()) continue
            val quantities: MutableMap<Int, BigDecimal> = HashMap<Int, BigDecimal>()
            var total = BigDecimal.ZERO
            for (index in active) {
                val quantity = positionAt(episodes.get(index), fillById, funding.occurredAt!!)
                quantities.put(index, quantity!!)
                total = total.add(quantity)
            }
            var allocated = BigDecimal.ZERO
            for (offset in active.indices) {
                val index = active.get(offset)
                val amount = if (offset == active.size - 1)
                    funding.amount!!.subtract(allocated)
                else
                    funding.amount!!.multiply(quantities.get(index)).divide(total, 18, RoundingMode.HALF_UP)
                allocated = allocated.add(amount)
                result.merge(index, amount!!) { obj: BigDecimal?, augend: BigDecimal -> obj!!.add(augend) }
            }
        }
        return result
    }

    private fun positionAt(episode: EpisodeDraft, fills: MutableMap<Long, TradingFill>, time: Instant): BigDecimal? {
        var result = BigDecimal.ZERO
        for (event in episode.events!!) {
            val fill = fills.get(event.fillId)
            if (fill != null && !fill.executedAt!!.isAfter(time)) result = event.positionQuantityAfter
        }
        return result
    }
}
