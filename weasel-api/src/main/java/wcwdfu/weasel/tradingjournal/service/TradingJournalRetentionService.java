package wcwdfu.weasel.tradingjournal.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EventDraft;
import wcwdfu.weasel.tradingjournal.domain.TradingFill;
import wcwdfu.weasel.tradingjournal.domain.TradingJournalFillRetentionPolicy;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository;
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
        Instant cutoff = policyService.cutoff(policy, now);
        List<TradingFill> allFills = repository.findAllFills(connectionId);
        List<EpisodeDraft> allEpisodes = reconstructor.reconstruct(allFills);
        List<Long> retainedFillIds = fillRetentionPolicy.retainedFillIds(
            allEpisodes, cutoff, policy.maxFills()
        );
        repository.pruneFillsTo(connectionId, retainedFillIds);
        repository.pruneFinancialEvents(connectionId, cutoff, policy.maxLedgerEvents());

        List<TradingFill> retainedFills = repository.findAllFills(connectionId);
        List<EpisodeDraft> retainedEpisodes = reconstructor.reconstruct(retainedFills);
        Map<Long, TradingFill> fillById = retainedFills.stream()
            .collect(java.util.stream.Collectors.toMap(TradingFill::id, fill -> fill));
        Map<Integer, BigDecimal> funding = allocateFunding(
            retainedEpisodes, fillById, repository.findFundingEvents(connectionId)
        );
        repository.replaceEpisodes(connectionId, retainedEpisodes, funding);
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
