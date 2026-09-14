package wcwdfu.weasel.batch.search.feature.generation;

import java.util.List;

record ChartWindowFeatureReplacement(
    int windowSize,
    long marketSymbolId,
    String interval,
    String featureVersion,
    ChartWindowFeatureTargetRange targetRange,
    List<ChartWindowFeatureRow> rows,
    boolean knownEmpty
) {
    ChartWindowFeatureReplacement(int windowSize, long marketSymbolId, String interval, String featureVersion,
        ChartWindowFeatureTargetRange targetRange, List<ChartWindowFeatureRow> rows) {
        this(windowSize, marketSymbolId, interval, featureVersion, targetRange, rows, false);
    }
    ChartWindowFeatureReplacement {
        rows = List.copyOf(rows);
    }
}
