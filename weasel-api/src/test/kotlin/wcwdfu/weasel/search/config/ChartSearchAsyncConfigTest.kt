package wcwdfu.weasel.search.config

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.core.task.TaskRejectedException
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class ChartSearchAsyncConfigTest {
    private val config = ChartSearchAsyncConfig()

    @Test
    @kotlin.Throws(Exception::class)
    fun usesAllFourWorkersBeforeQueuingAndRejectsBeyondTheBound() {
        val executor = executor(4, 16)
        val started = CountDownLatch(4)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(20)
        val rejectedTaskRan = AtomicBoolean()
        try {
            for (i in 0..3) {
                executor.execute(Runnable {
                    started.countDown()
                    try { release.await() } catch (exception: InterruptedException) {
                        Thread.currentThread().interrupt()
                    } finally {
                        finished.countDown()
                    }
                })
            }
            Assertions.assertThat(started.await(5, TimeUnit.SECONDS)).isTrue()
            Assertions.assertThat(executor.getCorePoolSize()).isEqualTo(4)
            Assertions.assertThat(executor.getMaxPoolSize()).isEqualTo(4)
            for (i in 0..15) executor.execute(Runnable { finished.countDown() })
            Assertions.assertThat(executor.getQueueSize()).isEqualTo(16)
            Assertions.assertThatThrownBy(ThrowingCallable { executor.execute(Runnable { rejectedTaskRan.set(true) }) })
                .isInstanceOf(TaskRejectedException::class.java)
            Assertions.assertThat(rejectedTaskRan).isFalse()
            release.countDown()
            Assertions.assertThat(finished.await(5, TimeUnit.SECONDS)).isTrue()
        } finally {
            release.countDown()
            executor.shutdown()
        }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun supportsZeroQueueCapacityWithoutRunningWorkOnTheSubmittingThread() {
        val executor = executor(1, 0)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            executor.execute(Runnable {
                started.countDown()
                try { release.await() } catch (exception: InterruptedException) {
                    Thread.currentThread().interrupt()
                }
            })
            Assertions.assertThat(started.await(5, TimeUnit.SECONDS)).isTrue()
            Assertions.assertThatThrownBy(ThrowingCallable {
                executor.execute(Runnable { throw AssertionError("A saturated executor must reject, not run inline.") })
            }).isInstanceOf(TaskRejectedException::class.java)
            Assertions.assertThat(executor.getQueueSize()).isZero()
        } finally {
            release.countDown()
            executor.shutdown()
        }
    }

    @ParameterizedTest
    @CsvSource("0,16,20", "-1,16,20", "4,-1,20", "4,16,-1")
    fun rejectsInvalidSettings(workers: Int, queue: Int, shutdownSeconds: Int) {
        Assertions.assertThatThrownBy(ThrowingCallable {
            config.chartSearchTaskExecutor(
                workers,
                queue,
                shutdownSeconds
            )
        })
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    private fun executor(workers: Int, queue: Int): ThreadPoolTaskExecutor {
        return config.chartSearchTaskExecutor(workers, queue, 5) as ThreadPoolTaskExecutor
    }
}
