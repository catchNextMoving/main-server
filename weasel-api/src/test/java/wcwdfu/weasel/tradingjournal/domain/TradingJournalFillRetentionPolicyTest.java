package wcwdfu.weasel.tradingjournal.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.LongStream;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EventDraft;

class TradingJournalFillRetentionPolicyTest {

    private final TradingJournalFillRetentionPolicy policy = new TradingJournalFillRetentionPolicy();

    @Test
    void keepsNewestWholeEpisodesWithinCutoffAndFillCap() {
        Instant cutoff = Instant.parse("2025-01-01T00:00:00Z");
        List<EpisodeDraft> episodes = List.of(
            episode("2026-03-01T00:00:00Z", 30L, 31L),
            episode("2026-02-01T00:00:00Z", 20L, 21L),
            episode("2024-12-31T23:59:59Z", 10L)
        );

        assertThat(policy.retainedFillIds(episodes, cutoff, 3)).containsExactlyInAnyOrder(30L, 31L);
    }

    @Test
    void sharedFlipFillMakesEpisodesOneAtomicRetentionComponent() {
        Instant cutoff = Instant.parse("2025-01-01T00:00:00Z");
        List<EpisodeDraft> episodes = List.of(
            episode("2026-03-01T00:00:00Z", 30L, 31L),
            episode("2026-03-01T00:00:01Z", 31L, 32L)
        );

        assertThat(policy.retainedFillIds(episodes, cutoff, 2)).isEmpty();
        assertThat(policy.retainedFillIds(episodes, cutoff, 3)).containsExactlyInAnyOrder(30L, 31L, 32L);
    }

    @Test
    void importantEpisodeProtectsItsWholeSharedFillComponentWithoutConsumingTheCap() {
        Instant cutoff = Instant.parse("2025-01-01T00:00:00Z");
        List<EpisodeDraft> episodes = List.of(
            episode("2024-01-01T00:00:00Z", 10L, 11L),
            episode("2024-01-01T00:00:01Z", 11L, 12L),
            episode("2026-03-01T00:00:00Z", 20L, 21L)
        );

        assertThat(policy.retainedFillIds(episodes, cutoff, 2, Set.of(10L, 11L)))
            .containsExactlyInAnyOrder(10L, 11L, 12L, 20L, 21L);
    }

    @Test
    void doesNotPartiallyKeepAnOversizedNewestEpisode() {
        assertThat(policy.retainedFillIds(
            List.of(episode("2026-03-01T00:00:00Z", 1L, 2L, 3L)),
            Instant.parse("2025-01-01T00:00:00Z"),
            2
        )).isEmpty();
    }

    @Test
    void enforcesTheExactFreeAndPaidFillCaps() {
        Instant cutoff = Instant.parse("2025-01-01T00:00:00Z");
        List<EpisodeDraft> episodes = LongStream.rangeClosed(1, 50_001)
            .mapToObj(id -> episode(
                Instant.parse("2026-01-01T00:00:00Z").plusMillis(id).toString(), id
            ))
            .toList();

        assertThat(policy.retainedFillIds(episodes, cutoff, 10_000)).hasSize(10_000);
        assertThat(policy.retainedFillIds(episodes, cutoff, 50_000)).hasSize(50_000);
    }

    private EpisodeDraft episode(String openedAt, Long... fillIds) {
        List<EventDraft> events = java.util.Arrays.stream(fillIds)
            .map(id -> new EventDraft(
                id, "INITIAL_ENTRY", BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO
            ))
            .toList();
        return new EpisodeDraft(
            1L, "BTCUSDT", "BOTH", "LONG", Instant.parse(openedAt), null,
            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, events
        );
    }
}
