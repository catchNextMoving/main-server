package wcwdfu.weasel.batch.search.feature.generation

import java.util.ArrayList
import java.util.Objects
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

import java.util.*
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.BiFunction

/** A bounded, per-pipeline batch. It owns no connection while collecting requests.  */
class ChartWindowFeatureBatchSession @kotlin.jvm.JvmOverloads constructor(
    write: BiFunction<MutableList<MutableList<ChartWindowFeatureReplacement>>, Int, MutableList<Long>>,
    concurrency: Int, symbolsPerBatch: Int, insertRows: Int, writePermits: Semaphore = Semaphore(concurrency, true)
) : AutoCloseable {
    private val write: BiFunction<MutableList<MutableList<ChartWindowFeatureReplacement>>, Int, MutableList<Long>>
    private val symbolsPerBatch: Int
    private val insertRows: Int
    private val executor: ExecutorService
    private val capacity: Semaphore
    private val writePermits: Semaphore
    private val pending: MutableList<Submission> = ArrayList<Submission>()
    private var closed = false

    init {
        require(!(concurrency < 1 || symbolsPerBatch < 1 || insertRows < 1)) { "Batch limits must be positive" }
        this.write =
            Objects.requireNonNull<BiFunction<MutableList<MutableList<ChartWindowFeatureReplacement>>, Int, MutableList<Long>>?>(
                write
            )
        this.writePermits = Objects.requireNonNull<Semaphore?>(writePermits)
        this.symbolsPerBatch = symbolsPerBatch
        this.insertRows = insertRows
        capacity = Semaphore(concurrency * symbolsPerBatch * 2, true)
        val threadNumber = AtomicInteger()
        executor = Executors.newFixedThreadPool(
            concurrency,
            ThreadFactory { task: Runnable -> Thread(task, "feature-bulk-writer-" + threadNumber.incrementAndGet()) })
    }

    fun submit(replacements: MutableList<ChartWindowFeatureReplacement>): CompletableFuture<Long> {
        return submitMeasured(replacements).thenApply<Long> { it.affectedRows }
    }

    fun submitMeasured(replacements: MutableList<ChartWindowFeatureReplacement>): CompletableFuture<ChartWindowFeatureWriteResult> {
        val submittedAt = System.nanoTime()
        // Validate before acquiring capacity: a malformed request must not leak a permit.
        val snapshot = java.util.List.copyOf<ChartWindowFeatureReplacement>(replacements)
        synchronized(this) {
            ensureOpen()
            if (snapshot.isEmpty()) return CompletableFuture.completedFuture<ChartWindowFeatureWriteResult?>(
                ChartWindowFeatureWriteResult.EMPTY
            )
        }
        try { capacity.acquire() } catch (failure: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Interrupted collecting feature writes", failure)
        }
        synchronized(this) {
            if (closed) {
                capacity.release()
                throw IllegalStateException("Feature batch is closed")
            }
            val submission = Submission(snapshot, submittedAt, CompletableFuture<ChartWindowFeatureWriteResult>())
            pending.add(submission)
            if (pending.size >= symbolsPerBatch) dispatch()
            return submission.result
        }
    }

    @Synchronized
    fun flush() { if (!pending.isEmpty()) dispatch() }

    private fun ensureOpen() {
        check(!closed) { "Feature batch is closed" }
    }

    private fun dispatch() {
        val group: MutableList<Submission> = java.util.List.copyOf<Submission>(pending)
        pending.clear()
        executor.execute(Runnable {
            try {
                // Queue time includes admission, group collection, executor wait, and the shared write gate.
                writePermits.acquire()
                val startedAt = System.nanoTime()
                var counts: MutableList<Long>
                var writeNanos: Long
                try {
                    counts = write.apply(
                        group.stream().map<MutableList<ChartWindowFeatureReplacement>?>(Submission::replacements)
                            .toList(), insertRows
                    )
                    writeNanos = System.nanoTime() - startedAt
                } finally {
                    writePermits.release()
                }
                check(counts.size == group.size) { "Missing bulk result" }
                for (i in group.indices) {
                    val submission = group.get(i)
                    submission.result.complete(
                        ChartWindowFeatureWriteResult(
                            counts.get(i), startedAt - submission.submittedAt, writeNanos
                        )
                    )
                }
            } catch (failure: Throwable) {
                if (failure is InterruptedException) Thread.currentThread().interrupt()
                for (submission in group) submission.result.completeExceptionally(failure)
            } finally {
                capacity.release(group.size)
            }
        })
    }

    override fun close() {
        synchronized(this) {
            if (!closed) {
                flush()
                closed = true
                executor.shutdown()
            }
        }
        var interrupted = false
        try {
            // Drain accepted writes before returning, including exceptional pipeline exits.
            while (!executor.isTerminated()) {
                try { executor.awaitTermination(1, TimeUnit.SECONDS) } catch (failure: InterruptedException) {
                    interrupted = true
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt()
        }
    }

    @kotlin.jvm.JvmRecord
    private data class Submission(
        val replacements: MutableList<ChartWindowFeatureReplacement>?, val submittedAt: Long,
        val result: CompletableFuture<ChartWindowFeatureWriteResult>
    )
}
