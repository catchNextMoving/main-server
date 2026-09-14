package wcwdfu.weasel.batch.search.feature.generation;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;

/** A bounded, per-pipeline batch. It owns no connection while collecting requests. */
public final class ChartWindowFeatureBatchSession implements AutoCloseable {
    private final BiFunction<List<List<ChartWindowFeatureReplacement>>, Integer, List<Long>> write;
    private final int symbolsPerBatch;
    private final int insertRows;
    private final ExecutorService executor;
    private final Semaphore capacity;
    private final Semaphore writePermits;
    private final List<Submission> pending = new ArrayList<>();
    private boolean closed;

    ChartWindowFeatureBatchSession(
        BiFunction<List<List<ChartWindowFeatureReplacement>>, Integer, List<Long>> write,
        int concurrency, int symbolsPerBatch, int insertRows) {
        this(write, concurrency, symbolsPerBatch, insertRows, new Semaphore(concurrency, true));
    }

    ChartWindowFeatureBatchSession(
        BiFunction<List<List<ChartWindowFeatureReplacement>>, Integer, List<Long>> write,
        int concurrency, int symbolsPerBatch, int insertRows, Semaphore writePermits) {
        if (concurrency < 1 || symbolsPerBatch < 1 || insertRows < 1) throw new IllegalArgumentException("Batch limits must be positive");
        this.write = Objects.requireNonNull(write);
        this.writePermits = Objects.requireNonNull(writePermits);
        this.symbolsPerBatch = symbolsPerBatch;
        this.insertRows = insertRows;
        capacity = new Semaphore(concurrency * symbolsPerBatch * 2, true);
        AtomicInteger threadNumber = new AtomicInteger();
        executor = Executors.newFixedThreadPool(concurrency,
            task -> new Thread(task, "feature-bulk-writer-" + threadNumber.incrementAndGet()));
    }

    CompletableFuture<Long> submit(List<ChartWindowFeatureReplacement> replacements) {
        return submitMeasured(replacements).thenApply(ChartWindowFeatureWriteResult::affectedRows);
    }

    CompletableFuture<ChartWindowFeatureWriteResult> submitMeasured(List<ChartWindowFeatureReplacement> replacements) {
        long submittedAt = System.nanoTime();
        // Validate before acquiring capacity: a malformed request must not leak a permit.
        var snapshot = List.copyOf(replacements);
        synchronized (this) {
            ensureOpen();
            if (snapshot.isEmpty()) return CompletableFuture.completedFuture(ChartWindowFeatureWriteResult.EMPTY);
        }
        try {
            capacity.acquire();
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted collecting feature writes", failure);
        }
        synchronized (this) {
            if (closed) {
                capacity.release();
                throw new IllegalStateException("Feature batch is closed");
            }
            var submission = new Submission(snapshot, submittedAt, new CompletableFuture<>());
            pending.add(submission);
            if (pending.size() >= symbolsPerBatch) dispatch();
            return submission.result();
        }
    }

    public synchronized void flush() {
        if (!pending.isEmpty()) dispatch();
    }

    private void ensureOpen() {
        if (closed) throw new IllegalStateException("Feature batch is closed");
    }

    private void dispatch() {
        var group = List.copyOf(pending);
        pending.clear();
        executor.execute(() -> {
            try {
                // Queue time includes admission, group collection, executor wait, and the shared write gate.
                writePermits.acquire();
                long startedAt = System.nanoTime();
                List<Long> counts;
                long writeNanos;
                try {
                    counts = write.apply(group.stream().map(Submission::replacements).toList(), insertRows);
                    writeNanos = System.nanoTime() - startedAt;
                } finally {
                    writePermits.release();
                }
                if (counts.size() != group.size()) throw new IllegalStateException("Missing bulk result");
                for (int i = 0; i < group.size(); i++) {
                    var submission = group.get(i);
                    submission.result().complete(new ChartWindowFeatureWriteResult(
                        counts.get(i), startedAt - submission.submittedAt(), writeNanos));
                }
            } catch (Throwable failure) {
                if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
                for (var submission : group) submission.result().completeExceptionally(failure);
            } finally {
                capacity.release(group.size());
            }
        });
    }

    @Override
    public void close() {
        synchronized (this) {
            if (!closed) {
                flush();
                closed = true;
                executor.shutdown();
            }
        }
        boolean interrupted = false;
        try {
            // Drain accepted writes before returning, including exceptional pipeline exits.
            while (!executor.isTerminated()) {
                try { executor.awaitTermination(1, TimeUnit.SECONDS); }
                catch (InterruptedException failure) { interrupted = true; }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private record Submission(List<ChartWindowFeatureReplacement> replacements, long submittedAt,
        CompletableFuture<ChartWindowFeatureWriteResult> result) { }
}
