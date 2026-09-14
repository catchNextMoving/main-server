package wcwdfu.weasel.batch.search.feature.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("small")
class ChartWindowFeatureWriteCoordinatorTest {
    private final List<ChartWindowFeatureReplacement> replacements = List.of(
        new ChartWindowFeatureReplacement(12, 1, "1h", "v1", null, List.of()));

    @Test
    void limitsOnlyConcurrentWritersAndReleasesEveryPermit() throws Exception {
        var writer = mock(ChartWindowFeatureSymbolWriter.class);
        var coordinator = new ChartWindowFeatureWriteCoordinator(writer, 4);
        var active = new AtomicInteger();
        var peak = new AtomicInteger();
        var entered = new CountDownLatch(4);
        var release = new CountDownLatch(1);
        when(writer.replaceAll(anyList())).thenAnswer(invocation -> {
            int running = active.incrementAndGet();
            peak.accumulateAndGet(running, Math::max);
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Timed out in test writer");
                return 1L;
            } finally { active.decrementAndGet(); }
        });
        try (var pool = Executors.newFixedThreadPool(8)) {
            var futures = java.util.stream.IntStream.range(0, 8)
                .mapToObj(i -> pool.submit(() -> coordinator.replaceAll(replacements))).toList();
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(active.get()).isEqualTo(4);
            } finally { release.countDown(); }
            for (var future : futures) assertThat(future.get(5, TimeUnit.SECONDS)).isEqualTo(1L);
        }
        assertThat(peak.get()).isEqualTo(4);
        assertThat(active.get()).isZero();
        verify(writer, times(8)).replaceAll(replacements);
    }

    @Test
    void failureReleasesPermitAndEmptyPlansDoNotStartTransactions() {
        var writer = mock(ChartWindowFeatureSymbolWriter.class);
        var coordinator = new ChartWindowFeatureWriteCoordinator(writer, 1);
        when(writer.replaceAll(anyList())).thenThrow(new IllegalStateException("write failed")).thenReturn(2L);
        assertThat(coordinator.replaceAll(List.of())).isZero();
        verifyNoInteractions(writer);
        assertThatThrownBy(() -> coordinator.replaceAll(replacements)).hasMessage("write failed");
        assertThat(coordinator.replaceAll(replacements)).isEqualTo(2L);
    }

    @Test
    void interruptionPreservesFlagAndDoesNotStartTransaction() throws Exception {
        var writer = mock(ChartWindowFeatureSymbolWriter.class);
        var coordinator = new ChartWindowFeatureWriteCoordinator(writer, 1);
        var interrupted = new java.util.concurrent.atomic.AtomicBoolean();
        var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
        Thread thread = new Thread(() -> {
            Thread.currentThread().interrupt();
            try { coordinator.replaceAll(replacements); } catch (Throwable exception) { failure.set(exception); }
            interrupted.set(Thread.currentThread().isInterrupted());
        });
        thread.start();
        thread.join(5000);
        assertThat(thread.isAlive()).isFalse();
        assertThat(failure.get()).isInstanceOf(IllegalStateException.class).hasCauseInstanceOf(InterruptedException.class);
        assertThat(interrupted.get()).isTrue();
        verifyNoInteractions(writer);
    }

    @Test
    void groupedSessionsAndSynchronousWritesShareTheSameConcurrencyLimit() throws Exception {
        var writer = mock(ChartWindowFeatureSymbolWriter.class);
        var bulkWriter = mock(ChartWindowFeatureBulkWriter.class);
        var coordinator = new ChartWindowFeatureWriteCoordinator(writer, 1, bulkWriter, true);
        var entered = new CountDownLatch(1);
        var overlapped = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var active = new AtomicInteger();
        var peak = new AtomicInteger();
        org.mockito.stubbing.Answer<Long> persist = invocation -> {
            int running = active.incrementAndGet();
            peak.accumulateAndGet(running, Math::max);
            if (running > 1) overlapped.countDown();
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Test timeout");
                return 1L;
            } finally { active.decrementAndGet(); }
        };
        when(writer.replaceAll(anyList())).thenAnswer(persist);
        when(bulkWriter.replaceAll(anyList(), anyInt())).thenAnswer(call -> List.of(persist.answer(call)));
        try (var first = coordinator.openBatchSession(); var second = coordinator.openBatchSession();
             var pool = Executors.newSingleThreadExecutor()) {
            var firstResult = first.submit(replacements);
            first.flush();
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                var secondResult = second.submit(replacements);
                second.flush();
                var synchronous = pool.submit(() -> coordinator.replaceAll(replacements));
                assertThat(overlapped.await(150, TimeUnit.MILLISECONDS)).isFalse();
                release.countDown();
                assertThat(firstResult.get(5, TimeUnit.SECONDS)).isEqualTo(1);
                assertThat(secondResult.get(5, TimeUnit.SECONDS)).isEqualTo(1);
                assertThat(synchronous.get(5, TimeUnit.SECONDS)).isEqualTo(1);
            } finally { release.countDown(); }
        }
        assertThat(peak.get()).isEqualTo(1);
        verify(bulkWriter, times(2)).replaceAll(anyList(), eq(100));
        verify(writer).replaceAll(replacements);
    }

    @Test
    void rejectsInvalidConcurrency() {
        for (int limit : new int[] {0, -1, 65}) {
            assertThatThrownBy(() -> new ChartWindowFeatureWriteCoordinator(null, limit))
                .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
