package wcwdfu.weasel.batch.search.feature.generation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class ChartWindowFeatureBatchSessionTest {
    @Test
    void waitsForCommittedGroupAndFlushesPartialTail() throws Exception {
        var writer = mock(ChartWindowFeatureBulkWriter.class);
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        when(writer.replaceAll(any(), anyInt())).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Test timeout");
            List<?> requests = call.getArgument(0);
            return requests.stream().map(ignored -> 7L).toList();
        });
        try (var batch = new ChartWindowFeatureBatchSession(writer::replaceAll, 1, 2, 100)) {
            var first = batch.submit(plan());
            assertThat(first).isNotDone();
            var second = batch.submit(plan());
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(first).isNotDone();
                assertThat(second).isNotDone();
            } finally { release.countDown(); }
            assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(7);
            assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo(7);
            var tail = batch.submit(plan());
            assertThat(tail).isNotDone();
            batch.flush();
            assertThat(tail.get(5, TimeUnit.SECONDS)).isEqualTo(7);
        }
    }

    @Test
    void groupFailureReachesEverySymbolAndFollowingGroupCanProceed() {
        var writer = mock(ChartWindowFeatureBulkWriter.class);
        when(writer.replaceAll(any(), anyInt())).thenThrow(new IllegalStateException("rollback"))
            .thenReturn(List.of(1L));
        try (var batch = new ChartWindowFeatureBatchSession(writer::replaceAll, 1, 2, 100)) {
            var first = batch.submit(plan());
            var second = batch.submit(plan());
            assertThatThrownBy(first::join).hasRootCauseMessage("rollback");
            assertThatThrownBy(second::join).hasRootCauseMessage("rollback");
            var retry = batch.submit(plan());
            batch.flush();
            assertThat(retry.join()).isEqualTo(1);
        }
    }

    @Test
    void closeDrainsAcceptedTailAndRejectsNewWrites() {
        var writer = mock(ChartWindowFeatureBulkWriter.class);
        when(writer.replaceAll(any(), anyInt())).thenReturn(List.of(1L));
        var batch = new ChartWindowFeatureBatchSession(writer::replaceAll, 1, 128, 100);
        assertThat(batch.submit(List.of()).join()).isZero();
        var pending = batch.submit(plan());
        batch.close();
        assertThat(pending.join()).isEqualTo(1);
        assertThatThrownBy(() -> batch.submit(plan())).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> batch.submit(List.of())).isInstanceOf(IllegalStateException.class);
        verify(writer).replaceAll(List.of(plan()), 100);
    }

    @Test
    void invalidSubmissionsDoNotConsumeCapacity() throws Exception {
        var writer = mock(ChartWindowFeatureBulkWriter.class);
        when(writer.replaceAll(any(), anyInt())).thenReturn(List.of(1L));
        try (var batch = new ChartWindowFeatureBatchSession(writer::replaceAll, 1, 1, 100)) {
            for (int attempt = 0; attempt < 3; attempt++) {
                assertThatThrownBy(() -> batch.submit(java.util.Arrays.asList((ChartWindowFeatureReplacement) null)))
                    .isInstanceOf(NullPointerException.class);
            }
            assertThat(batch.submit(plan()).get(5, TimeUnit.SECONDS)).isEqualTo(1);
        }
    }

    @Test
    void everyCloseCallerWaitsForAcceptedWrites() throws Exception {
        var entered = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var batch = new ChartWindowFeatureBatchSession((requests, rows) -> {
            entered.countDown();
            try {
                if (!release.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("Test timeout");
            } catch (InterruptedException failure) { throw new IllegalStateException(failure); }
            return List.of(1L);
        }, 1, 128, 100);
        var pending = batch.submit(plan());
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            var first = pool.submit(batch::close);
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                var second = pool.submit(batch::close);
                assertThatThrownBy(() -> second.get(150, TimeUnit.MILLISECONDS))
                    .isInstanceOf(java.util.concurrent.TimeoutException.class);
                release.countDown();
                second.get(5, TimeUnit.SECONDS);
                first.get(5, TimeUnit.SECONDS);
                assertThat(pending.join()).isEqualTo(1);
            } finally { release.countDown(); }
        } finally { batch.close(); }
    }

    private List<ChartWindowFeatureReplacement> plan() {
        return List.of(new ChartWindowFeatureReplacement(12, 1, "1h", "chart-window-v1", null, List.of()));
    }

    @Test
    void measuredWritesIncludeGateWaitAndShareOnlyTheGroupWriteDuration() throws Exception {
        var gate = new java.util.concurrent.Semaphore(0);
        var writer = mock(ChartWindowFeatureBulkWriter.class);
        when(writer.replaceAll(any(), anyInt())).thenReturn(List.of(3L, 4L));
        try (var batch = new ChartWindowFeatureBatchSession(writer::replaceAll, 1, 2, 100, gate)) {
            var first = batch.submitMeasured(plan());
            var second = batch.submitMeasured(plan());
            try {
                assertThatThrownBy(() -> first.get(30, TimeUnit.MILLISECONDS))
                    .isInstanceOf(java.util.concurrent.TimeoutException.class);
                org.mockito.Mockito.verifyNoInteractions(writer);
            } finally { gate.release(); }
            var a = first.get(5, TimeUnit.SECONDS);
            var b = second.get(5, TimeUnit.SECONDS);
            assertThat(a.affectedRows()).isEqualTo(3);
            assertThat(b.affectedRows()).isEqualTo(4);
            assertThat(a.queueNanos()).isGreaterThanOrEqualTo(TimeUnit.MILLISECONDS.toNanos(30));
            assertThat(a.writeNanos()).isEqualTo(b.writeNanos()).isNotNegative();
            assertThat(a.queueNanos()).isGreaterThanOrEqualTo(b.queueNanos());
        }
    }
}
