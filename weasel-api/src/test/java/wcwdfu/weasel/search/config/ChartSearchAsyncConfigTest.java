package wcwdfu.weasel.search.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

class ChartSearchAsyncConfigTest {

    private final ChartSearchAsyncConfig config = new ChartSearchAsyncConfig();

    @Test
    void usesAllFourWorkersBeforeQueuingAndRejectsBeyondTheBound() throws Exception {
        ThreadPoolTaskExecutor executor = executor(4, 16);
        CountDownLatch started = new CountDownLatch(4);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch finished = new CountDownLatch(20);
        AtomicBoolean rejectedTaskRan = new AtomicBoolean();
        try {
            for (int i = 0; i < 4; i++) {
                executor.execute(() -> {
                    started.countDown();
                    try {
                        release.await();
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    } finally {
                        finished.countDown();
                    }
                });
            }
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(executor.getCorePoolSize()).isEqualTo(4);
            assertThat(executor.getMaxPoolSize()).isEqualTo(4);
            for (int i = 0; i < 16; i++) executor.execute(finished::countDown);
            assertThat(executor.getQueueSize()).isEqualTo(16);
            assertThatThrownBy(() -> executor.execute(() -> rejectedTaskRan.set(true)))
                .isInstanceOf(TaskRejectedException.class);
            assertThat(rejectedTaskRan).isFalse();
            release.countDown();
            assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            release.countDown();
            executor.shutdown();
        }
    }

    @Test
    void supportsZeroQueueCapacityWithoutRunningWorkOnTheSubmittingThread() throws Exception {
        ThreadPoolTaskExecutor executor = executor(1, 0);
        CountDownLatch started = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try {
            executor.execute(() -> {
                started.countDown();
                try {
                    release.await();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
            });
            assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
            assertThatThrownBy(() -> executor.execute(() -> {
                throw new AssertionError("A saturated executor must reject, not run inline.");
            })).isInstanceOf(TaskRejectedException.class);
            assertThat(executor.getQueueSize()).isZero();
        } finally {
            release.countDown();
            executor.shutdown();
        }
    }

    @ParameterizedTest
    @CsvSource({"0,16,20", "-1,16,20", "4,-1,20", "4,16,-1"})
    void rejectsInvalidSettings(int workers, int queue, int shutdownSeconds) {
        assertThatThrownBy(() -> config.chartSearchTaskExecutor(workers, queue, shutdownSeconds))
            .isInstanceOf(IllegalArgumentException.class);
    }

    private ThreadPoolTaskExecutor executor(int workers, int queue) {
        return (ThreadPoolTaskExecutor) config.chartSearchTaskExecutor(workers, queue, 5);
    }
}
