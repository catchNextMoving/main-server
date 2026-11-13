package wcwdfu.weasel.tradingjournal.domain

import org.springframework.stereotype.Component
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EventDraft
import java.time.Instant
import java.util.function.Function

@Component
class TradingJournalFillRetentionPolicy {
    @kotlin.jvm.JvmOverloads
    fun retainedFillIds(
        episodes: MutableList<EpisodeDraft>,
        cutoff: Instant,
        maximumFills: Int,
        protectedFillIds: MutableSet<Long> = mutableSetOf<Long>()
    ): MutableList<Long>? {
        if (episodes.isEmpty()) return mutableListOf<Long>()
        val parent = IntArray(episodes.size)
        val firstEpisodeByFill: MutableMap<Long, Int> = HashMap<Long, Int>()
        for (index in episodes.indices) {
            parent[index] = index
            for (event in episodes.get(index).events!!) {
                val other = firstEpisodeByFill.putIfAbsent(event.fillId, index)
                if (other != null) union(parent, index, other)
            }
        }
        val components: MutableMap<Int, MutableComponent> = HashMap<Int, MutableComponent>()
        for (index in episodes.indices) {
            val episode = episodes.get(index)
            val component = components.computeIfAbsent(
                find(parent, index)
            ) { ignored: Int -> MutableComponent() }
            component.earliestOpenedAt = if (component.earliestOpenedAt == null
                || episode.openedAt!!.isBefore(component.earliestOpenedAt)
            )
                episode.openedAt
            else
                component.earliestOpenedAt
            component.latestOpenedAt = if (component.latestOpenedAt == null
                || episode.openedAt!!.isAfter(component.latestOpenedAt)
            )
                episode.openedAt
            else
                component.latestOpenedAt
            episode.events!!.forEach({ event: EventDraft -> component.fillIds.add(event.fillId) })
            if (episode.events.stream().anyMatch { event: EventDraft -> protectedFillIds.contains(event.fillId) }) {
                component.protectedByImportantEpisode = true
            }
        }
        val newestFirst: MutableList<MutableComponent> = ArrayList<MutableComponent>(components.values)
        newestFirst.sortWith(
            Comparator
                .comparing<MutableComponent, Instant>(Function { component: MutableComponent -> component.latestOpenedAt })
                .reversed()
                .thenComparing<Long>(
                    Function { component: MutableComponent ->
                        component.fillIds.stream()
                            .min(Comparator { obj: Long?, anotherLong: Long -> obj!!.compareTo(anotherLong) })
                            .orElse(0L)
                    },
                    Comparator.reverseOrder<Long?>()
                )
        )
        val retained: MutableSet<Long> = LinkedHashSet<Long>()
        newestFirst.stream()
            .filter { component: MutableComponent -> component.protectedByImportantEpisode }
            .forEach { component: MutableComponent -> retained.addAll(component.fillIds) }
        var ordinaryRetained = 0
        for (component in newestFirst) {
            if (component.protectedByImportantEpisode) continue
            if (component.earliestOpenedAt!!.isBefore(cutoff)) break
            val additions: MutableSet<Long> = HashSet<Long>(component.fillIds)
            additions.removeAll(retained)
            if (ordinaryRetained + additions.size > maximumFills) break
            retained.addAll(component.fillIds)
            ordinaryRetained += additions.size
        }
        return java.util.List.copyOf<Long>(retained)
    }

    private fun find(parent: IntArray, value: Int): Int {
        if (parent[value] != value) parent[value] = find(parent, parent[value])
        return parent[value]
    }

    private fun union(parent: IntArray, left: Int, right: Int) {
        val leftRoot = find(parent, left)
        val rightRoot = find(parent, right)
        if (leftRoot != rightRoot) parent[rightRoot] = leftRoot
    }

    private class MutableComponent {
        val fillIds: MutableSet<Long> = LinkedHashSet<Long>()
        var earliestOpenedAt: Instant? = null
        var latestOpenedAt: Instant? = null
        var protectedByImportantEpisode = false
    }
}
