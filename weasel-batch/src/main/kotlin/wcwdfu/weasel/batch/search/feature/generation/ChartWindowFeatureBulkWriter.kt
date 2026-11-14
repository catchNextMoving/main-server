package wcwdfu.weasel.batch.search.feature.generation

import kotlin.math.min
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Component
class ChartWindowFeatureBulkWriter(
    private val writer: ChartWindowFeatureWriter
) {

    // Futures are completed only after this proxy has committed the entire group.
    @Transactional
    fun replaceAll(
        requests: MutableList<MutableList<ChartWindowFeatureReplacement>>,
        insertRows: Int
    ): MutableList<Long>? {
        require(insertRows >= 1) { "insertRows must be positive" }
        val grouped: MutableMap<TableKey, MutableList<ChartWindowFeatureRow>> =
            LinkedHashMap<TableKey, MutableList<ChartWindowFeatureRow>>()
        val keys: HashSet<RowKey> = HashSet<RowKey>()
        for (request in requests) {
            for (replacement in request) {
                for (row in replacement.rows!!) {
                    val key = RowKey(
                        replacement.windowSize, row.marketSymbolId, row.interval,
                        row.windowStartTime, row.featureVersion
                    )
                    require(keys.add(key)) { "Overlapping feature requests in a bulk group" }
                    grouped.computeIfAbsent(
                        TableKey(
                            replacement.windowSize,
                            replacement.interval
                        )
                    ) { ignored: TableKey -> ArrayList<ChartWindowFeatureRow>() }.add(row)
                }
            }
        }
        val affected: MutableList<Long> = ArrayList<Long>()
        for (request in requests) {
            var count: Long = 0
            for (replacement in request) {
                count += writer.deleteRange(
                    replacement.windowSize, replacement.marketSymbolId, replacement.interval,
                    replacement.featureVersion, replacement.targetRange!!
                ).toLong()
                count += replacement.rows!!.size.toLong()
            }
            affected.add(count)
        }
        for (entry in grouped.entries) {
            val rows = entry.value
            var from = 0
            while (from < rows.size) {
                val chunk = rows.subList(from, min(rows.size, from + insertRows))
                check(
                    writer.writeAll(
                        entry.key.windowSize,
                        chunk
                    ) == chunk.size
                ) { "Bulk feature write count did not match submitted rows" }
                from += insertRows
            }
        }
        return java.util.List.copyOf<Long>(affected)
    }

    @kotlin.jvm.JvmRecord
    private data class TableKey(val windowSize: Int, val interval: String?)

    @kotlin.jvm.JvmRecord
    private data class RowKey(
        val windowSize: Int,
        val symbolId: Long,
        val interval: String?,
        val start: Instant?,
        val version: String?
    )
}
