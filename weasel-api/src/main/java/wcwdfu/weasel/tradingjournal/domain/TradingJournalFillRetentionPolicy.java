package wcwdfu.weasel.tradingjournal.domain;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft;

@Component
public class TradingJournalFillRetentionPolicy {

    public List<Long> retainedFillIds(List<EpisodeDraft> episodes, Instant cutoff, int maximumFills) {
        return retainedFillIds(episodes, cutoff, maximumFills, Set.of());
    }

    public List<Long> retainedFillIds(
        List<EpisodeDraft> episodes,
        Instant cutoff,
        int maximumFills,
        Set<Long> protectedFillIds
    ) {
        if (episodes.isEmpty()) return List.of();
        int[] parent = new int[episodes.size()];
        Map<Long, Integer> firstEpisodeByFill = new HashMap<>();
        for (int index = 0; index < episodes.size(); index++) {
            parent[index] = index;
            for (var event : episodes.get(index).events()) {
                Integer other = firstEpisodeByFill.putIfAbsent(event.fillId(), index);
                if (other != null) union(parent, index, other);
            }
        }
        Map<Integer, MutableComponent> components = new HashMap<>();
        for (int index = 0; index < episodes.size(); index++) {
            EpisodeDraft episode = episodes.get(index);
            MutableComponent component = components.computeIfAbsent(
                find(parent, index), ignored -> new MutableComponent()
            );
            component.earliestOpenedAt = component.earliestOpenedAt == null
                || episode.openedAt().isBefore(component.earliestOpenedAt)
                ? episode.openedAt() : component.earliestOpenedAt;
            component.latestOpenedAt = component.latestOpenedAt == null
                || episode.openedAt().isAfter(component.latestOpenedAt)
                ? episode.openedAt() : component.latestOpenedAt;
            episode.events().forEach(event -> component.fillIds.add(event.fillId()));
            if (episode.events().stream().anyMatch(event -> protectedFillIds.contains(event.fillId()))) {
                component.protectedByImportantEpisode = true;
            }
        }
        List<MutableComponent> newestFirst = new ArrayList<>(components.values());
        newestFirst.sort(Comparator
            .comparing((MutableComponent component) -> component.latestOpenedAt).reversed()
            .thenComparing(component -> component.fillIds.stream().min(Long::compareTo).orElse(0L),
                Comparator.reverseOrder()));
        Set<Long> retained = new LinkedHashSet<>();
        newestFirst.stream()
            .filter(component -> component.protectedByImportantEpisode)
            .forEach(component -> retained.addAll(component.fillIds));
        int ordinaryRetained = 0;
        for (MutableComponent component : newestFirst) {
            if (component.protectedByImportantEpisode) continue;
            if (component.earliestOpenedAt.isBefore(cutoff)) break;
            Set<Long> additions = new HashSet<>(component.fillIds);
            additions.removeAll(retained);
            if (ordinaryRetained + additions.size() > maximumFills) break;
            retained.addAll(component.fillIds);
            ordinaryRetained += additions.size();
        }
        return List.copyOf(retained);
    }

    private int find(int[] parent, int value) {
        if (parent[value] != value) parent[value] = find(parent, parent[value]);
        return parent[value];
    }

    private void union(int[] parent, int left, int right) {
        int leftRoot = find(parent, left);
        int rightRoot = find(parent, right);
        if (leftRoot != rightRoot) parent[rightRoot] = leftRoot;
    }

    private static final class MutableComponent {
        private final Set<Long> fillIds = new LinkedHashSet<>();
        private Instant earliestOpenedAt;
        private Instant latestOpenedAt;
        private boolean protectedByImportantEpisode;
    }
}
