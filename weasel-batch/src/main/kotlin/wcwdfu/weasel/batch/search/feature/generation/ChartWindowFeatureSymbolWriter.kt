package wcwdfu.weasel.batch.search.feature.generation

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

@Component
class ChartWindowFeatureSymbolWriter(
    private val writer: ChartWindowFeatureWriter
) {

    @Value("\${binance.feature.skip-empty-deletes:false}")
    private val skipEmptyDeletes = false

    // Invoked through a separate bean so the transaction spans every range in this symbol/month.
    @Transactional
    fun replaceAll(replacements: MutableList<ChartWindowFeatureReplacement>): Long {
        var affected: Long = 0
        for (replacement in replacements) {
            if (skipEmptyDeletes && replacement.knownEmpty) {
                affected += writer.writeAll(replacement.windowSize, replacement.rows!!).toLong()
                continue
            }
            affected += writer.replaceAll(
                replacement.windowSize, replacement.marketSymbolId,
                replacement.interval, replacement.featureVersion, replacement.targetRange!!, replacement.rows!!
            ).toLong()
        }
        return affected
    }
}
