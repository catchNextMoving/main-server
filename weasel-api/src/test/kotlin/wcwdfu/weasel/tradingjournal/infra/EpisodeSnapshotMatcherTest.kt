package wcwdfu.weasel.tradingjournal.infra

import java.util.ArrayList
import java.util.Arrays

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.assertj.core.api.iterable.ThrowingExtractor
import org.junit.jupiter.api.Test
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EventDraft
import wcwdfu.weasel.tradingjournal.infra.EpisodeSnapshotMatcher.EpisodeMatch
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EpisodeSnapshot
import java.math.BigDecimal
import java.time.Instant
import java.util.*
import java.util.function.Predicate

class EpisodeSnapshotMatcherTest {
    @Test
    fun exactOpeningFillWinsBeforeLargerOverlapAndTiesUseCanonicalOrder() {
        val episodes = java.util.List.of<EpisodeDraft>(
            episode(1L, "BOTH", "LONG", 10L),
            episode(1L, "BOTH", "LONG", 20L, 30L)
        )
        val exact = snapshot(1L, 1L, 10L, "BOTH", "LONG", 10L, 20L, 30L)
        val tied = snapshot(2L, 1L, 99L, "BOTH", "LONG", 10L, 20L)

        val result = EpisodeSnapshotMatcher.assign(episodes, java.util.List.of<EpisodeSnapshot>(exact, tied))

        Assertions.assertThat<EpisodeMatch?>(result.assignments!!.get(0))
            .extracting<Long?, RuntimeException?>(ThrowingExtractor { match: EpisodeMatch -> match.snapshot!!.id })
            .containsExactly(1L, 2L)
        Assertions.assertThat<EpisodeMatch?>(result.assignments.get(1)).isEmpty()
    }

    @Test
    fun sharedFillCandidatesStillUseLargestOverlapWithoutCrossingEpisodeLane() {
        val episodes = java.util.List.of<EpisodeDraft>(
            episode(1L, "BOTH", "LONG", 100L),
            episode(1L, "BOTH", "LONG", 100L, 101L),
            episode(1L, "BOTH", "SHORT", 100L, 101L),
            episode(1L, "LONG", "LONG", 100L, 101L),
            episode(2L, "BOTH", "LONG", 100L, 101L)
        )
        val snapshot = snapshot(1L, 1L, 999L, "BOTH", "LONG", 100L, 101L)

        val result = EpisodeSnapshotMatcher.assign(episodes, java.util.List.of<EpisodeSnapshot>(snapshot))

        Assertions.assertThat<EpisodeMatch?>(result.assignments!!.get(1)).singleElement()
            .satisfies(ThrowingConsumer { match: EpisodeMatch ->
                Assertions.assertThat<EpisodeSnapshot?>(match.snapshot).isSameAs(snapshot)
                Assertions.assertThat(match.overlap).isEqualTo(2)
            })
        Assertions.assertThat<EpisodeMatch?>(result.assignments.get(0)).isEmpty()
        Assertions.assertThat<MutableList<EpisodeMatch>?>(result.assignments.subList(2, 5))
            .allMatch(Predicate { obj: MutableList<EpisodeMatch>? -> obj!!.isEmpty() })
        Assertions.assertThat(result.candidateComparisons).isEqualTo(2)
    }

    @Test
    fun fiftyThousandSingleFillEpisodesRequireOnlyOneCandidateComparisonEach() {
        val size = 50000
        val episodes: MutableList<EpisodeDraft> = ArrayList<EpisodeDraft>(size)
        val snapshots: MutableList<EpisodeSnapshot> = ArrayList<EpisodeSnapshot>(size)
        for (index in 0..<size) {
            val fillId = index + 1L
            episodes.add(episode(1L, "BOTH", "LONG", fillId))
            snapshots.add(snapshot(fillId, 1L, fillId, "BOTH", "LONG", fillId))
        }

        val result = EpisodeSnapshotMatcher.assign(episodes, snapshots)

        Assertions.assertThat(result.candidateComparisons).isEqualTo(size.toLong())
        Assertions.assertThat<MutableList<EpisodeMatch>?>(result.assignments).hasSize(size)
        Assertions.assertThat<EpisodeMatch?>(result.assignments!!.first()).singleElement()
            .satisfies(ThrowingConsumer { match: EpisodeMatch ->
                Assertions.assertThat(match.snapshot!!.id).isEqualTo(1L)
            })
        Assertions.assertThat<EpisodeMatch?>(result.assignments.last()).singleElement()
            .satisfies(ThrowingConsumer { match: EpisodeMatch ->
                Assertions.assertThat(match.snapshot!!.id).isEqualTo(size.toLong())
            })
    }

    private fun episode(
        marketSymbolId: Long,
        positionKey: String?,
        direction: String?,
        vararg fillIds: Long?
    ): EpisodeDraft {
        val events = Arrays.stream<Long?>(fillIds)
            .map<EventDraft> { fillId: Long ->
                EventDraft(
                    fillId, "INITIAL_ENTRY", BigDecimal.ONE, BigDecimal.ONE,
                    BigDecimal.ZERO, BigDecimal.ZERO
                )
            }
            .toList()
        return EpisodeDraft(
            marketSymbolId, "BTCUSDT", positionKey, direction,
            Instant.EPOCH.plusMillis(fillIds[0]!!), null,
            BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, events
        )
    }

    private fun snapshot(
        id: Long,
        marketSymbolId: Long,
        openingFillId: Long,
        positionKey: String?,
        direction: String?,
        vararg fillIds: Long?
    ): EpisodeSnapshot {
        return EpisodeSnapshot(
            id, marketSymbolId, openingFillId, positionKey, direction,
            null, false, false, java.util.Set.copyOf<Long>(Arrays.asList<Long?>(*fillIds))
        )
    }
}
