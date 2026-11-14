package wcwdfu.weasel.batch.binance.daily.execution

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.springframework.mock.env.MockEnvironment
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.function.IntBinaryOperator

class DailySymbolPipelineExecutorTest {
    @Test
    fun shouldUseFourWorkersByDefault() {
        val executor = DailySymbolPipelineExecutor(MockEnvironment())

        try { Assertions.assertThat(executor.workerCount()).isEqualTo(4) } finally {
            executor.shutdown()
        }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun shouldLimitConcurrentTasksAndReuseWorkersAcrossPasses() {
        val executor = DailySymbolPipelineExecutor(
            MockEnvironment().withProperty("daily-symbol-worker-count", "2")
        )
        val activeTaskCount = AtomicInteger()
        val maximumActiveTaskCount = AtomicInteger()
        val completedTaskCount = AtomicInteger()
        val firstWorkersStarted = CountDownLatch(2)
        val releaseTasks = CountDownLatch(1)
        val task = Runnable {
            val active = activeTaskCount.incrementAndGet()
            maximumActiveTaskCount.accumulateAndGet(active, IntBinaryOperator { a: Int, b: Int -> Math.max(a, b) })
            firstWorkersStarted.countDown()
            try {
                releaseTasks.await()
                completedTaskCount.incrementAndGet()
            } catch (exception: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IllegalStateException(exception)
            } finally {
                activeTaskCount.decrementAndGet()
            }
        }

        try {
            val firstPass = CompletableFuture.runAsync(
                Runnable { executor.executeAll(java.util.List.of<Runnable>(task, task, task, task, task, task)) }
            )
            Assertions.assertThat(firstWorkersStarted.await(5, TimeUnit.SECONDS)).isTrue()
            Assertions.assertThat(maximumActiveTaskCount).hasValue(2)
            releaseTasks.countDown()
            firstPass.get(5, TimeUnit.SECONDS)

            executor.executeAll(java.util.List.of<Runnable>(Runnable { completedTaskCount.incrementAndGet() }))

            Assertions.assertThat(completedTaskCount).hasValue(7)
            Assertions.assertThat(maximumActiveTaskCount).hasValue(2)
        } finally {
            releaseTasks.countDown()
            executor.shutdown()
        }
    }

    @Test
    fun shouldRejectUnsafeWorkerCounts() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            DailySymbolPipelineExecutor(
                MockEnvironment().withProperty("daily-symbol-worker-count", "0")
            )
        }).isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("between 1 and 64")

        Assertions.assertThatThrownBy(ThrowingCallable {
            DailySymbolPipelineExecutor(
                MockEnvironment().withProperty("daily-symbol-worker-count", "65")
            )
        }).isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("between 1 and 64")
    }
}
