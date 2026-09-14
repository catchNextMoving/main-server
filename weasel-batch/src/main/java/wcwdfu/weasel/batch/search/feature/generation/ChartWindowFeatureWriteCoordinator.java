package wcwdfu.weasel.batch.search.feature.generation;

import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
class ChartWindowFeatureWriteCoordinator {
    private static final int SYMBOLS_PER_BATCH = 128;
    private static final int INSERT_ROWS = 100;
    private final ChartWindowFeatureSymbolWriter writer;
    private final Semaphore permits;
    private final ChartWindowFeatureBulkWriter bulkWriter;
    private final int concurrency;
    private final boolean grouped;

    ChartWindowFeatureWriteCoordinator(ChartWindowFeatureSymbolWriter writer, int concurrency) {
        this(writer, concurrency, null, false);
    }

    @Autowired
    ChartWindowFeatureWriteCoordinator(ChartWindowFeatureSymbolWriter writer,
        @Value("${binance.feature.write-concurrency:8}") int concurrency,
        ChartWindowFeatureBulkWriter bulkWriter,
        @Value("${binance.feature.grouped-inserts:true}") boolean grouped) {
        if (concurrency < 1 || concurrency > 64) throw new IllegalArgumentException("Feature write concurrency must be 1..64");
        this.writer = writer;
        this.permits = new Semaphore(concurrency, true);
        this.bulkWriter = bulkWriter;
        this.concurrency = concurrency;
        this.grouped = grouped;
    }

    ChartWindowFeatureBatchSession openBatchSession() {
        return grouped ? new ChartWindowFeatureBatchSession(
            bulkWriter::replaceAll, concurrency, SYMBOLS_PER_BATCH, INSERT_ROWS, permits) : null;
    }

    public long replaceAll(List<ChartWindowFeatureReplacement> replacements) {
        return replaceAllMeasured(replacements).affectedRows();
    }

    ChartWindowFeatureWriteResult replaceAllMeasured(List<ChartWindowFeatureReplacement> replacements) {
        if (replacements.isEmpty()) return ChartWindowFeatureWriteResult.EMPTY;
        long submittedAt = System.nanoTime();
        return withPermit(() -> {
            long startedAt = System.nanoTime();
            long affected = writer.replaceAll(replacements);
            return new ChartWindowFeatureWriteResult(affected, startedAt - submittedAt, System.nanoTime() - startedAt);
        });
    }

    private <T> T withPermit(Supplier<T> write) {
        try {
            permits.acquire();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting to write chart window features", exception);
        }
        try {
            // Acquire before entering the transactional proxy: waiting workers consume no DB connections.
            return write.get();
        } finally {
            permits.release();
        }
    }
}
