package wcwdfu.weasel.tradingjournal.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EventDraft;
import wcwdfu.weasel.tradingjournal.domain.TradingFill;
import wcwdfu.weasel.tradingjournal.domain.TradingJournalFillRetentionPolicy;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EpisodeSnapshot;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalPolicy;

@Service
public class TradingJournalRetentionService {

    private final TradingJournalRepository repository;
    private final PositionEpisodeReconstructor reconstructor;
    private final TradingJournalFillRetentionPolicy fillRetentionPolicy;
    private final TradingJournalPolicyService policyService;

    public TradingJournalRetentionService(
        TradingJournalRepository repository,
        PositionEpisodeReconstructor reconstructor,
        TradingJournalFillRetentionPolicy fillRetentionPolicy,
        TradingJournalPolicyService policyService
    ) {
        this.repository = repository;
        this.reconstructor = reconstructor;
        this.fillRetentionPolicy = fillRetentionPolicy;
        this.policyService = policyService;
    }

    @Transactional
    public void applyAndRebuild(long connectionId, JournalPolicy policy, Instant now) {
        long userAccountId = repository.findConnectionOwnerId(connectionId);
        repository.lockUserAccount(userAccountId);
        repository.lockConnection(connectionId);
        Instant cutoff = policyService.cutoff(policy, now);
        List<TradingFill> allFills = repository.findAllFills(connectionId);
        List<EpisodeDraft> allEpisodes = reconstructor.reconstruct(allFills);
        List<EpisodeSnapshot> importantSnapshots = repository.findEpisodeSnapshots(connectionId).stream()
            .filter(EpisodeSnapshot::important)
            .toList();
        Set<Long> importantFillIds = importantSnapshots.stream()
            .flatMap(snapshot -> snapshot.fillIds().stream())
            .collect(java.util.stream.Collectors.toCollection(java.util.LinkedHashSet::new));
        List<TradingJournalRepository.LedgerRecord> importantFundingEvents = importantFundingEvents(
            allEpisodes, importantSnapshots, repository.findFundingEvents(connectionId)
        );
        importantFillIds.addAll(fundingDependencyFillIds(allEpisodes, importantFundingEvents));
        List<Long> importantFundingEventIds = importantFundingEvents.stream()
            .map(TradingJournalRepository.LedgerRecord::id)
            .toList();
        List<Long> retainedFillIds = fillRetentionPolicy.retainedFillIds(
            allEpisodes, cutoff, policy.maxFills(), importantFillIds
        );
        repository.pruneFillsTo(connectionId, retainedFillIds);
        repository.pruneFinancialEvents(
            connectionId, cutoff, policy.maxLedgerEvents(), importantFundingEventIds
        );

        List<TradingFill> retainedFills = repository.findAllFills(connectionId);
        List<EpisodeDraft> retainedEpisodes = reconstructor.reconstruct(retainedFills);
        Map<Long, TradingFill> fillById = retainedFills.stream()
            .collect(java.util.stream.Collectors.toMap(TradingFill::id, fill -> fill));
        Map<Integer, BigDecimal> funding = allocateFunding(
            retainedEpisodes, fillById, repository.findFundingEvents(connectionId)
        );
        repository.replaceEpisodes(connectionId, retainedEpisodes, funding);
        repository.rebuildSymbolSummary(connectionId);
    }

    private List<TradingJournalRepository.LedgerRecord> importantFundingEvents(
        List<EpisodeDraft> episodes,
        List<EpisodeSnapshot> importantSnapshots,
        List<TradingJournalRepository.LedgerRecord> fundingEvents
    ) {
        Map<Long, TradingJournalRepository.LedgerRecord> retained = new java.util.LinkedHashMap<>();
        for (EpisodeDraft episode : episodes) {
            boolean important = importantSnapshots.stream().anyMatch(snapshot -> matches(snapshot, episode));
            if (!important) continue;
            for (var funding : fundingEvents) {
                boolean within = !funding.occurredAt().isBefore(episode.openedAt())
                    && (episode.closedAt() == null || funding.occurredAt().isBefore(episode.closedAt()));
                if (within && episode.symbol().equals(funding.symbol())) retained.put(funding.id(), funding);
            }
        }
        return List.copyOf(retained.values());
    }

    private boolean matches(EpisodeSnapshot snapshot, EpisodeDraft episode) {
        if (snapshot.marketSymbolId() != episode.marketSymbolId()
            || !snapshot.positionKey().equals(episode.positionKey())
            || !snapshot.direction().equals(episode.direction())) return false;
        return episode.events().stream().anyMatch(event -> snapshot.fillIds().contains(event.fillId()));
    }

    private Set<Long> fundingDependencyFillIds(
        List<EpisodeDraft> episodes,
        List<TradingJournalRepository.LedgerRecord> fundingEvents
    ) {
        Set<Long> retained = new java.util.LinkedHashSet<>();
        for (var funding : fundingEvents) {
            for (EpisodeDraft episode : episodes) {
                boolean active = !funding.occurredAt().isBefore(episode.openedAt())
                    && (episode.closedAt() == null || funding.occurredAt().isBefore(episode.closedAt()));
                if (!active || !episode.symbol().equals(funding.symbol())) continue;
                episode.events().forEach(event -> retained.add(event.fillId()));
            }
        }
        return retained;
    }

    private Map<Integer, BigDecimal> allocateFunding(
        List<EpisodeDraft> episodes,
        Map<Long, TradingFill> fillById,
        List<TradingJournalRepository.LedgerRecord> fundingEvents
    ) {
        Map<Integer, BigDecimal> result = new HashMap<>();
        for (var funding : fundingEvents) {
            List<Integer> active = new ArrayList<>();
            for (int index = 0; index < episodes.size(); index++) {
                EpisodeDraft episode = episodes.get(index);
                boolean within = !funding.occurredAt().isBefore(episode.openedAt())
                    && (episode.closedAt() == null || funding.occurredAt().isBefore(episode.closedAt()));
                if (within && episode.symbol().equals(funding.symbol())) active.add(index);
            }
            if (active.isEmpty()) continue;
            Map<Integer, BigDecimal> quantities = new HashMap<>();
            BigDecimal total = BigDecimal.ZERO;
            for (Integer index : active) {
                BigDecimal quantity = positionAt(episodes.get(index), fillById, funding.occurredAt());
                quantities.put(index, quantity);
                total = total.add(quantity);
            }
            BigDecimal allocated = BigDecimal.ZERO;
            for (int offset = 0; offset < active.size(); offset++) {
                int index = active.get(offset);
                BigDecimal amount = offset == active.size() - 1
                    ? funding.amount().subtract(allocated)
                    : funding.amount().multiply(quantities.get(index)).divide(total, 18, RoundingMode.HALF_UP);
                allocated = allocated.add(amount);
                result.merge(index, amount, BigDecimal::add);
            }
        }
        return result;
    }

    private BigDecimal positionAt(EpisodeDraft episode, Map<Long, TradingFill> fills, Instant time) {
        BigDecimal result = BigDecimal.ZERO;
        for (EventDraft event : episode.events()) {
            TradingFill fill = fills.get(event.fillId());
            if (fill != null && !fill.executedAt().isAfter(time)) result = event.positionQuantityAfter();
        }
        return result;
    }
}
