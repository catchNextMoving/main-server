package wcwdfu.weasel.batch.search.feature.generation;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
class ChartWindowFeatureBulkWriter {
    private final ChartWindowFeatureWriter writer;

    // Futures are completed only after this proxy has committed the entire group.
    @Transactional
    public List<Long> replaceAll(List<List<ChartWindowFeatureReplacement>> requests, int insertRows) {
        if (insertRows < 1) throw new IllegalArgumentException("insertRows must be positive");
        Map<TableKey, List<ChartWindowFeatureRow>> grouped = new LinkedHashMap<>();
        var keys = new HashSet<RowKey>();
        for (var request : requests) {
            for (var replacement : request) {
                for (var row : replacement.rows()) {
                    var key = new RowKey(replacement.windowSize(), row.marketSymbolId(), row.interval(),
                        row.windowStartTime(), row.featureVersion());
                    if (!keys.add(key)) throw new IllegalArgumentException("Overlapping feature requests in a bulk group");
                    grouped.computeIfAbsent(new TableKey(replacement.windowSize(), replacement.interval()), ignored -> new ArrayList<>()).add(row);
                }
            }
        }
        List<Long> affected = new ArrayList<>();
        for (var request : requests) {
            long count = 0;
            for (var replacement : request) {
                count += writer.deleteRange(replacement.windowSize(), replacement.marketSymbolId(), replacement.interval(),
                    replacement.featureVersion(), replacement.targetRange());
                count += replacement.rows().size();
            }
            affected.add(count);
        }
        for (var entry : grouped.entrySet()) {
            List<ChartWindowFeatureRow> rows = entry.getValue();
            for (int from = 0; from < rows.size(); from += insertRows) {
                var chunk = rows.subList(from, Math.min(rows.size(), from + insertRows));
                if (writer.writeAll(entry.getKey().windowSize(), chunk) != chunk.size()) {
                    throw new IllegalStateException("Bulk feature write count did not match submitted rows");
                }
            }
        }
        return List.copyOf(affected);
    }

    private record TableKey(int windowSize, String interval) { }
    private record RowKey(int windowSize, long symbolId, String interval, java.time.Instant start, String version) { }
}
