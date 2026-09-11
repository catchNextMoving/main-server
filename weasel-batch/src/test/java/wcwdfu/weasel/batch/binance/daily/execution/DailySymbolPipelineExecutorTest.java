package wcwdfu.weasel.batch.binance.daily.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class DailySymbolPipelineExecutorTest {

    @Test
    void shouldUseFourWorkersByDefault() {
        DailySymbolPipelineExecutor executor = new DailySymbolPipelineExecutor(new MockEnvironment());

        try {
            assertThat(executor.workerCount()).isEqualTo(4);
        } finally {
            executor.shutdown();
        }
    }

    @Test
    void shouldLimitConcurrentTasksAndReuseWorkersAcrossPasses() throws Exception {
        DailySymbolPipelineExecutor executor = new DailySymbolPipelineExecutor(
            new MockEnvironment().withProperty("daily-symbol-worker-count", "2")
        );
        AtomicInteger activeTaskCount = new AtomicInteger();
        AtomicInteger maximumActiveTaskCount = new AtomicInteger();
        AtomicInteger completedTaskCount = new AtomicInteger();
        CountDownLatch firstWorkersStarted = new CountDownLatch(2);
        CountDownLatch releaseTasks = new CountDownLatch(1);
        Runnable task = () -> {
            int active = activeTaskCount.incrementAndGet();
            maximumActiveTaskCount.accumulateAndGet(active, Math::max);
            firstWorkersStarted.countDown();
            try {
                releaseTasks.await();
                completedTaskCount.incrementAndGet();
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(exception);
            } finally {
                activeTaskCount.decrementAndGet();
            }
        };

        try {
            CompletableFuture<Void> firstPass = CompletableFuture.runAsync(
                () -> executor.executeAll(List.of(task, task, task, task, task, task))
            );
            assertThat(firstWorkersStarted.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(maximumActiveTaskCount).hasValue(2);
            releaseTasks.countDown();
            firstPass.get(5, TimeUnit.SECONDS);

            executor.executeAll(List.of(completedTaskCount::incrementAndGet));

            assertThat(completedTaskCount).hasValue(7);
            assertThat(maximumActiveTaskCount).hasValue(2);
        } finally {
            releaseTasks.countDown();
            executor.shutdown();
        }
    }

    @Test
    void shouldRejectUnsafeWorkerCounts() {
        assertThatThrownBy(() -> new DailySymbolPipelineExecutor(
            new MockEnvironment().withProperty("daily-symbol-worker-count", "0")
        )).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("between 1 and 64");

        assertThatThrownBy(() -> new DailySymbolPipelineExecutor(
            new MockEnvironment().withProperty("daily-symbol-worker-count", "65")
        )).isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("between 1 and 64");
    }
}
