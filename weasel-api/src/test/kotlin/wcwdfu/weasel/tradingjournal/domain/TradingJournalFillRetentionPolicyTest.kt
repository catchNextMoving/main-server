package wcwdfu.weasel.tradingjournal.domain

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EventDraft
import java.math.BigDecimal
import java.time.Instant
import java.util.*
import java.util.function.LongFunction
import java.util.stream.LongStream

class TradingJournalFillRetentionPolicyTest {
    private val policy = TradingJournalFillRetentionPolicy()

    @Test
    fun keepsNewestWholeEpisodesWithinCutoffAndFillCap() {
        val cutoff = Instant.parse("2025-01-01T00:00:00Z")
        val episodes = java.util.List.of<EpisodeDraft>(
            episode("2026-03-01T00:00:00Z", 30L, 31L),
            episode("2026-02-01T00:00:00Z", 20L, 21L),
            episode("2024-12-31T23:59:59Z", 10L)
        )

        Assertions.assertThat<Long?>(policy.retainedFillIds(episodes, cutoff, 3)).containsExactlyInAnyOrder(30L, 31L)
    }

    @Test
    fun sharedFlipFillMakesEpisodesOneAtomicRetentionComponent() {
        val cutoff = Instant.parse("2025-01-01T00:00:00Z")
        val episodes = java.util.List.of<EpisodeDraft>(
            episode("2026-03-01T00:00:00Z", 30L, 31L),
            episode("2026-03-01T00:00:01Z", 31L, 32L)
        )

        Assertions.assertThat<Long?>(policy.retainedFillIds(episodes, cutoff, 2)).isEmpty()
        Assertions.assertThat<Long?>(policy.retainedFillIds(episodes, cutoff, 3))
            .containsExactlyInAnyOrder(30L, 31L, 32L)
    }

    @Test
    fun importantEpisodeProtectsItsWholeSharedFillComponentWithoutConsumingTheCap() {
        val cutoff = Instant.parse("2025-01-01T00:00:00Z")
        val episodes = java.util.List.of<EpisodeDraft>(
            episode("2024-01-01T00:00:00Z", 10L, 11L),
            episode("2024-01-01T00:00:01Z", 11L, 12L),
            episode("2026-03-01T00:00:00Z", 20L, 21L)
        )

        Assertions.assertThat<Long?>(policy.retainedFillIds(episodes, cutoff, 2, mutableSetOf<Long>(10L, 11L)))
            .containsExactlyInAnyOrder(10L, 11L, 12L, 20L, 21L)
    }

    @Test
    fun doesNotPartiallyKeepAnOversizedNewestEpisode() {
        Assertions.assertThat<Long?>(
            policy.retainedFillIds(
                java.util.List.of<EpisodeDraft>(episode("2026-03-01T00:00:00Z", 1L, 2L, 3L)),
                Instant.parse("2025-01-01T00:00:00Z"),
                2
            )
        ).isEmpty()
    }

    @Test
    fun enforcesTheExactFreeAndPaidFillCaps() {
        val cutoff = Instant.parse("2025-01-01T00:00:00Z")
        val episodes = LongStream.rangeClosed(1, 50001)
            .mapToObj<EpisodeDraft?>(LongFunction { id: Long ->
                episode(
                    Instant.parse("2026-01-01T00:00:00Z").plusMillis(id).toString(), id
                )
            })
            .toList()

        Assertions.assertThat<Long?>(policy.retainedFillIds(episodes, cutoff, 10000)).hasSize(10000)
        Assertions.assertThat<Long?>(policy.retainedFillIds(episodes, cutoff, 50000)).hasSize(50000)
    }

    private fun episode(openedAt: String, vararg fillIds: Long?): EpisodeDraft {
        val events = Arrays.stream<Long?>(fillIds)
            .map<EventDraft> { id: Long ->
                EventDraft(
                    id, "INITIAL_ENTRY", BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO
                )
            }
            .toList()
        return EpisodeDraft(
            1L, "BTCUSDT", "BOTH", "LONG", Instant.parse(openedAt), null,
            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, events
        )
    }
}
