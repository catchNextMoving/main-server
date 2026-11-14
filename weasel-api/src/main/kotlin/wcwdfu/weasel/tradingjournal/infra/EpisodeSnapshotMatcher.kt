package wcwdfu.weasel.tradingjournal.infra

import java.util.ArrayList
import java.util.Collections
import java.util.HashMap

import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EpisodeSnapshot
import java.util.*

object EpisodeSnapshotMatcher {
    fun assign(episodes: MutableList<EpisodeDraft>, snapshots: MutableList<EpisodeSnapshot>): AssignmentResult {
        val lanes: MutableMap<EpisodeLane, LaneIndex> = HashMap<EpisodeLane, LaneIndex>()
        for (episodeIndex in episodes.indices) {
            val episode = episodes.get(episodeIndex)
            val lane = lanes.computeIfAbsent(EpisodeLane.from(episode)) { ignored: EpisodeLane -> LaneIndex() }
            for (event in episode.events!!) lane.add(event.fillId, episodeIndex)
        }

        val assignments: MutableList<MutableList<EpisodeMatch>> = ArrayList<MutableList<EpisodeMatch>>(
            Collections.nCopies<MutableList<EpisodeMatch>?>(episodes.size, mutableListOf<EpisodeMatch>())
        )
        val overlapCounts = IntArray(episodes.size)
        val touchedEpisodeIndexes = IntArray(episodes.size)
        var candidateComparisons: Long = 0
        for (snapshot in snapshots) {
            val lane = lanes.get(EpisodeLane.from(snapshot))
            if (lane == null) continue
            var touchedCount = 0
            for (fillId in snapshot.fillIds!!) {
                val primary = lane.primaryEpisode(fillId)
                if (primary == null) continue
                touchedCount = countOverlap(primary, overlapCounts, touchedEpisodeIndexes, touchedCount)
                for (duplicate in lane.duplicateEpisodes(fillId)!!) {
                    touchedCount = EpisodeSnapshotMatcher.countOverlap(
                        duplicate,
                        overlapCounts,
                        touchedEpisodeIndexes,
                        touchedCount
                    )
                }
            }

            var bestIndex = -1
            var bestOverlap = 0
            var bestExact = false
            for (touchedIndex in 0..<touchedCount) {
                val candidateIndex = touchedEpisodeIndexes[touchedIndex]
                val overlap = overlapCounts[candidateIndex]
                val exact = (snapshot.openingFillId
                        == episodes.get(candidateIndex).events!!.first().fillId)
                if (bestIndex < 0 || exact && !bestExact || exact == bestExact && (overlap > bestOverlap
                            || overlap == bestOverlap && candidateIndex < bestIndex)
                ) {
                    bestIndex = candidateIndex
                    bestOverlap = overlap
                    bestExact = exact
                }
                overlapCounts[candidateIndex] = 0
            }
            candidateComparisons += touchedCount.toLong()
            if (bestIndex < 0) continue
            var matches = assignments.get(bestIndex)
            if (matches.isEmpty()) {
                matches = ArrayList<EpisodeMatch>()
                assignments.set(bestIndex, matches)
            }
            matches.add(EpisodeMatch(snapshot, bestOverlap))
        }
        return AssignmentResult(assignments, candidateComparisons)
    }

    private fun countOverlap(
        episodeIndex: Int,
        overlapCounts: IntArray,
        touchedEpisodeIndexes: IntArray,
        touchedCount: Int
    ): Int {
        var touchedCount = touchedCount
        if (overlapCounts[episodeIndex] == 0) touchedEpisodeIndexes[touchedCount++] = episodeIndex
        overlapCounts[episodeIndex]++
        return touchedCount
    }

    @kotlin.jvm.JvmRecord
    data class AssignmentResult(
        val assignments: MutableList<MutableList<EpisodeMatch>>?,
        val candidateComparisons: Long
    )

    @kotlin.jvm.JvmRecord
    data class EpisodeMatch(val snapshot: EpisodeSnapshot?, val overlap: Int)

    @kotlin.jvm.JvmRecord
    private data class EpisodeLane(val marketSymbolId: Long, val positionKey: String?, val direction: String?) {
        companion object {
            fun from(episode: EpisodeDraft): EpisodeLane {
                return EpisodeLane(episode.marketSymbolId, episode.positionKey, episode.direction)
            }

            fun from(snapshot: EpisodeSnapshot): EpisodeLane {
                return EpisodeLane(snapshot.marketSymbolId, snapshot.positionKey, snapshot.direction)
            }
        }
    }

    private class LaneIndex {
        private val primaryEpisodeByFill: MutableMap<Long, Int> = HashMap<Long, Int>()
        private var duplicateEpisodesByFill: MutableMap<Long, MutableList<Int>>? = null

        fun add(fillId: Long, episodeIndex: Int) {
            val primary = primaryEpisodeByFill.putIfAbsent(fillId, episodeIndex)
            if (primary == null || primary == episodeIndex) return
            if (duplicateEpisodesByFill == null) duplicateEpisodesByFill = HashMap<Long, MutableList<Int>>()
            val duplicates = duplicateEpisodesByFill!!.computeIfAbsent(
                fillId
            ) { ignored: Long -> ArrayList<Int>() }
            if (duplicates.isEmpty() || duplicates.last() != episodeIndex) duplicates.add(episodeIndex)
        }

        fun primaryEpisode(fillId: Long): Int? { return primaryEpisodeByFill.get(fillId) }

        fun duplicateEpisodes(fillId: Long): MutableList<Int>? {
            if (duplicateEpisodesByFill == null) return mutableListOf<Int>()
            return duplicateEpisodesByFill!!.getOrDefault(fillId, mutableListOf<Int>())
        }
    }
}
