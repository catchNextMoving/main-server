package wcwdfu.weasel.tradingjournal.infra;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EventDraft;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EpisodeSnapshot;

class EpisodeSnapshotMatcherTest {

    @Test
    void exactOpeningFillWinsBeforeLargerOverlapAndTiesUseCanonicalOrder() {
        List<EpisodeDraft> episodes = List.of(
            episode(1L, "BOTH", "LONG", 10L),
            episode(1L, "BOTH", "LONG", 20L, 30L)
        );
        EpisodeSnapshot exact = snapshot(1L, 1L, 10L, "BOTH", "LONG", 10L, 20L, 30L);
        EpisodeSnapshot tied = snapshot(2L, 1L, 99L, "BOTH", "LONG", 10L, 20L);

        var result = EpisodeSnapshotMatcher.assign(episodes, List.of(exact, tied));

        assertThat(result.assignments().get(0)).extracting(match -> match.snapshot().id())
            .containsExactly(1L, 2L);
        assertThat(result.assignments().get(1)).isEmpty();
    }

    @Test
    void sharedFillCandidatesStillUseLargestOverlapWithoutCrossingEpisodeLane() {
        List<EpisodeDraft> episodes = List.of(
            episode(1L, "BOTH", "LONG", 100L),
            episode(1L, "BOTH", "LONG", 100L, 101L),
            episode(1L, "BOTH", "SHORT", 100L, 101L),
            episode(1L, "LONG", "LONG", 100L, 101L),
            episode(2L, "BOTH", "LONG", 100L, 101L)
        );
        EpisodeSnapshot snapshot = snapshot(1L, 1L, 999L, "BOTH", "LONG", 100L, 101L);

        var result = EpisodeSnapshotMatcher.assign(episodes, List.of(snapshot));

        assertThat(result.assignments().get(1)).singleElement()
            .satisfies(match -> {
                assertThat(match.snapshot()).isSameAs(snapshot);
                assertThat(match.overlap()).isEqualTo(2);
            });
        assertThat(result.assignments().get(0)).isEmpty();
        assertThat(result.assignments().subList(2, 5)).allMatch(List::isEmpty);
        assertThat(result.candidateComparisons()).isEqualTo(2);
    }

    @Test
    void fiftyThousandSingleFillEpisodesRequireOnlyOneCandidateComparisonEach() {
        int size = 50_000;
        List<EpisodeDraft> episodes = new ArrayList<>(size);
        List<EpisodeSnapshot> snapshots = new ArrayList<>(size);
        for (int index = 0; index < size; index++) {
            long fillId = index + 1L;
            episodes.add(episode(1L, "BOTH", "LONG", fillId));
            snapshots.add(snapshot(fillId, 1L, fillId, "BOTH", "LONG", fillId));
        }

        var result = EpisodeSnapshotMatcher.assign(episodes, snapshots);

        assertThat(result.candidateComparisons()).isEqualTo(size);
        assertThat(result.assignments()).hasSize(size);
        assertThat(result.assignments().getFirst()).singleElement()
            .satisfies(match -> assertThat(match.snapshot().id()).isEqualTo(1L));
        assertThat(result.assignments().getLast()).singleElement()
            .satisfies(match -> assertThat(match.snapshot().id()).isEqualTo(size));
    }

    private EpisodeDraft episode(long marketSymbolId, String positionKey, String direction, Long... fillIds) {
        List<EventDraft> events = Arrays.stream(fillIds)
            .map(fillId -> new EventDraft(
                fillId, "INITIAL_ENTRY", BigDecimal.ONE, BigDecimal.ONE,
                BigDecimal.ZERO, BigDecimal.ZERO
            ))
            .toList();
        return new EpisodeDraft(
            marketSymbolId, "BTCUSDT", positionKey, direction,
            Instant.EPOCH.plusMillis(fillIds[0]), null,
            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, events
        );
    }

    private EpisodeSnapshot snapshot(
        long id,
        long marketSymbolId,
        long openingFillId,
        String positionKey,
        String direction,
        Long... fillIds
    ) {
        return new EpisodeSnapshot(
            id, marketSymbolId, openingFillId, positionKey, direction,
            null, false, false, Set.copyOf(Arrays.asList(fillIds))
        );
    }
}
