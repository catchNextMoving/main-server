package wcwdfu.weasel.tradingjournal.infra;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import wcwdfu.weasel.tradingjournal.domain.PositionEpisodeReconstructor.EpisodeDraft;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalRepository.EpisodeSnapshot;

final class EpisodeSnapshotMatcher {

    private EpisodeSnapshotMatcher() {
    }

    static AssignmentResult assign(List<EpisodeDraft> episodes, List<EpisodeSnapshot> snapshots) {
        Map<EpisodeLane, LaneIndex> lanes = new HashMap<>();
        for (int episodeIndex = 0; episodeIndex < episodes.size(); episodeIndex++) {
            EpisodeDraft episode = episodes.get(episodeIndex);
            LaneIndex lane = lanes.computeIfAbsent(EpisodeLane.from(episode), ignored -> new LaneIndex());
            for (var event : episode.events()) lane.add(event.fillId(), episodeIndex);
        }

        List<List<EpisodeMatch>> assignments = new ArrayList<>(
            Collections.nCopies(episodes.size(), List.of())
        );
        int[] overlapCounts = new int[episodes.size()];
        int[] touchedEpisodeIndexes = new int[episodes.size()];
        long candidateComparisons = 0;
        for (EpisodeSnapshot snapshot : snapshots) {
            LaneIndex lane = lanes.get(EpisodeLane.from(snapshot));
            if (lane == null) continue;
            int touchedCount = 0;
            for (long fillId : snapshot.fillIds()) {
                Integer primary = lane.primaryEpisode(fillId);
                if (primary == null) continue;
                touchedCount = countOverlap(primary, overlapCounts, touchedEpisodeIndexes, touchedCount);
                for (int duplicate : lane.duplicateEpisodes(fillId)) {
                    touchedCount = countOverlap(duplicate, overlapCounts, touchedEpisodeIndexes, touchedCount);
                }
            }

            int bestIndex = -1;
            int bestOverlap = 0;
            boolean bestExact = false;
            for (int touchedIndex = 0; touchedIndex < touchedCount; touchedIndex++) {
                int candidateIndex = touchedEpisodeIndexes[touchedIndex];
                int overlap = overlapCounts[candidateIndex];
                boolean exact = snapshot.openingFillId()
                    == episodes.get(candidateIndex).events().getFirst().fillId();
                if (bestIndex < 0 || exact && !bestExact
                    || exact == bestExact && (overlap > bestOverlap
                    || overlap == bestOverlap && candidateIndex < bestIndex)) {
                    bestIndex = candidateIndex;
                    bestOverlap = overlap;
                    bestExact = exact;
                }
                overlapCounts[candidateIndex] = 0;
            }
            candidateComparisons += touchedCount;
            if (bestIndex < 0) continue;
            List<EpisodeMatch> matches = assignments.get(bestIndex);
            if (matches.isEmpty()) {
                matches = new ArrayList<>();
                assignments.set(bestIndex, matches);
            }
            matches.add(new EpisodeMatch(snapshot, bestOverlap));
        }
        return new AssignmentResult(assignments, candidateComparisons);
    }

    private static int countOverlap(
        int episodeIndex,
        int[] overlapCounts,
        int[] touchedEpisodeIndexes,
        int touchedCount
    ) {
        if (overlapCounts[episodeIndex] == 0) touchedEpisodeIndexes[touchedCount++] = episodeIndex;
        overlapCounts[episodeIndex]++;
        return touchedCount;
    }

    record AssignmentResult(List<List<EpisodeMatch>> assignments, long candidateComparisons) {
    }

    record EpisodeMatch(EpisodeSnapshot snapshot, int overlap) {
    }

    private record EpisodeLane(long marketSymbolId, String positionKey, String direction) {

        static EpisodeLane from(EpisodeDraft episode) {
            return new EpisodeLane(episode.marketSymbolId(), episode.positionKey(), episode.direction());
        }

        static EpisodeLane from(EpisodeSnapshot snapshot) {
            return new EpisodeLane(snapshot.marketSymbolId(), snapshot.positionKey(), snapshot.direction());
        }
    }

    private static final class LaneIndex {
        private final Map<Long, Integer> primaryEpisodeByFill = new HashMap<>();
        private Map<Long, List<Integer>> duplicateEpisodesByFill;

        void add(long fillId, int episodeIndex) {
            Integer primary = primaryEpisodeByFill.putIfAbsent(fillId, episodeIndex);
            if (primary == null || primary == episodeIndex) return;
            if (duplicateEpisodesByFill == null) duplicateEpisodesByFill = new HashMap<>();
            List<Integer> duplicates = duplicateEpisodesByFill.computeIfAbsent(
                fillId, ignored -> new ArrayList<>()
            );
            if (duplicates.isEmpty() || duplicates.getLast() != episodeIndex) duplicates.add(episodeIndex);
        }

        Integer primaryEpisode(long fillId) {
            return primaryEpisodeByFill.get(fillId);
        }

        List<Integer> duplicateEpisodes(long fillId) {
            if (duplicateEpisodesByFill == null) return List.of();
            return duplicateEpisodesByFill.getOrDefault(fillId, List.of());
        }
    }
}
