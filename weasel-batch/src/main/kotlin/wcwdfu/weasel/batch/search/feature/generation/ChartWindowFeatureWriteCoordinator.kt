package wcwdfu.weasel.batch.search.feature.generation

import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.util.concurrent.Semaphore
import java.util.function.BiFunction
import java.util.function.Supplier

@Component
class ChartWindowFeatureWriteCoordinator @Autowired constructor(
    writer: ChartWindowFeatureSymbolWriter,
    @Value("\${binance.feature.write-concurrency:8}") concurrency: Int,
    bulkWriter: ChartWindowFeatureBulkWriter?,
    @Value("\${binance.feature.grouped-inserts:true}") grouped: Boolean
) {
    private val writer: ChartWindowFeatureSymbolWriter
    private val permits: Semaphore
    private val bulkWriter: ChartWindowFeatureBulkWriter?
    private val concurrency: Int
    private val grouped: Boolean

    constructor(writer: ChartWindowFeatureSymbolWriter, concurrency: Int) : this(writer, concurrency, null, false)

    init {
        require(!(concurrency < 1 || concurrency > 64)) { "Feature write concurrency must be 1..64" }
        this.writer = writer
        this.permits = Semaphore(concurrency, true)
        this.bulkWriter = bulkWriter
        this.concurrency = concurrency
        this.grouped = grouped
    }

    fun openBatchSession(): ChartWindowFeatureBatchSession? {
        return if (grouped) ChartWindowFeatureBatchSession(
            BiFunction { requests: MutableList<MutableList<ChartWindowFeatureReplacement>>?, insertRows: Int ->
                bulkWriter!!.replaceAll(
                    requests!!,
                    insertRows
                )!!
            }, concurrency, SYMBOLS_PER_BATCH, INSERT_ROWS, permits
        ) else null
    }

    fun replaceAll(replacements: MutableList<ChartWindowFeatureReplacement>): Long {
        return replaceAllMeasured(replacements)!!.affectedRows
    }

    fun replaceAllMeasured(replacements: MutableList<ChartWindowFeatureReplacement>): ChartWindowFeatureWriteResult? {
        if (replacements.isEmpty()) return ChartWindowFeatureWriteResult.Companion.EMPTY
        val submittedAt = System.nanoTime()
        return withPermit<ChartWindowFeatureWriteResult?>(Supplier {
            val startedAt = System.nanoTime()
            val affected = writer.replaceAll(replacements)
            ChartWindowFeatureWriteResult(affected, startedAt - submittedAt, System.nanoTime() - startedAt)
        })
    }

    private fun <T> withPermit(write: Supplier<T>): T {
        try { permits.acquire() } catch (exception: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted while waiting to write chart window features", exception)
        }
        try {
            // Acquire before entering the transactional proxy: waiting workers consume no DB connections.
            return write.get()
        } finally {
            permits.release()
        }
    }

    companion object {
        private const val SYMBOLS_PER_BATCH = 128
        private const val INSERT_ROWS = 100
    }
}
