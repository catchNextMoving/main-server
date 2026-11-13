package wcwdfu.weasel.batch.search.feature.generation

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.function.IntBinaryOperator
import java.util.function.IntFunction
import java.util.stream.IntStream

@Tag("small")
class ChartWindowFeatureWriteCoordinatorTest {
    private val replacements: MutableList<ChartWindowFeatureReplacement> = java.util.List.of<ChartWindowFeatureReplacement>(
        ChartWindowFeatureReplacement(12, 1, "1h", "v1", null, mutableListOf<ChartWindowFeatureRow>())
    )

    @Test
    @kotlin.Throws(Exception::class)
    fun limitsOnlyConcurrentWritersAndReleasesEveryPermit() {
        val writer: ChartWindowFeatureSymbolWriter =
            Mockito.mock<ChartWindowFeatureSymbolWriter>(ChartWindowFeatureSymbolWriter::class.java)
        val coordinator = ChartWindowFeatureWriteCoordinator(writer, 4)
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val entered = CountDownLatch(4)
        val release = CountDownLatch(1)
        org.mockito.kotlin.whenever(writer.replaceAll(ArgumentMatchers.anyList<ChartWindowFeatureReplacement?>()))
            .thenAnswer(Answer { invocation: InvocationOnMock ->
                val running = active.incrementAndGet()
                peak.accumulateAndGet(running, IntBinaryOperator { a: Int, b: Int -> Math.max(a, b) })
                entered.countDown()
                try {
                    check(release.await(5, TimeUnit.SECONDS)) { "Timed out in test writer" }
                    return@Answer 1L
                } finally {
                    active.decrementAndGet()
                }
            })
        Executors.newFixedThreadPool(8).use { pool ->
            val futures = IntStream.range(0, 8)
                .mapToObj<Future<Long?>?>(IntFunction { i: Int ->
                    pool.submit<Long?>(Callable {
                        coordinator.replaceAll(
                            replacements
                        )
                    })
                }).toList()
            try {
                Assertions.assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue()
                Assertions.assertThat(active.get()).isEqualTo(4)
            } finally {
                release.countDown()
            }
            for (future in futures) Assertions.assertThat(future.get(5, TimeUnit.SECONDS)).isEqualTo(1L)
        }
        Assertions.assertThat(peak.get()).isEqualTo(4)
        Assertions.assertThat(active.get()).isZero()
        Mockito.verify<ChartWindowFeatureSymbolWriter>(writer, Mockito.times(8)).replaceAll(replacements)
    }

    @Test
    fun failureReleasesPermitAndEmptyPlansDoNotStartTransactions() {
        val writer: ChartWindowFeatureSymbolWriter =
            Mockito.mock<ChartWindowFeatureSymbolWriter>(ChartWindowFeatureSymbolWriter::class.java)
        val coordinator = ChartWindowFeatureWriteCoordinator(writer, 1)
        org.mockito.kotlin.whenever(writer.replaceAll(ArgumentMatchers.anyList<ChartWindowFeatureReplacement?>())).thenThrow(
            IllegalStateException("write failed")
        ).thenReturn(2L)
        Assertions.assertThat(coordinator.replaceAll(mutableListOf<ChartWindowFeatureReplacement>())).isZero()
        Mockito.verifyNoInteractions(writer)
        Assertions.assertThatThrownBy(ThrowingCallable { coordinator.replaceAll(replacements) })
            .hasMessage("write failed")
        Assertions.assertThat(coordinator.replaceAll(replacements)).isEqualTo(2L)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun interruptionPreservesFlagAndDoesNotStartTransaction() {
        val writer: ChartWindowFeatureSymbolWriter? =
            Mockito.mock<ChartWindowFeatureSymbolWriter>(ChartWindowFeatureSymbolWriter::class.java)
        val coordinator = ChartWindowFeatureWriteCoordinator(writer!!, 1)
        val interrupted = AtomicBoolean()
        val failure = AtomicReference<Throwable?>()
        val thread = Thread(Runnable {
            Thread.currentThread().interrupt()
            try { coordinator.replaceAll(replacements) } catch (exception: Throwable) {
                failure.set(exception)
            }
            interrupted.set(Thread.currentThread().isInterrupted())
        })
        thread.start()
        thread.join(5000)
        Assertions.assertThat(thread.isAlive()).isFalse()
        Assertions.assertThat<Throwable?>(failure.get()).isInstanceOf(IllegalStateException::class.java)
            .hasCauseInstanceOf(
                InterruptedException::class.java
            )
        Assertions.assertThat(interrupted.get()).isTrue()
        Mockito.verifyNoInteractions(writer)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun groupedSessionsAndSynchronousWritesShareTheSameConcurrencyLimit() {
        val writer: ChartWindowFeatureSymbolWriter =
            Mockito.mock<ChartWindowFeatureSymbolWriter>(ChartWindowFeatureSymbolWriter::class.java)
        val bulkWriter: ChartWindowFeatureBulkWriter =
            Mockito.mock<ChartWindowFeatureBulkWriter>(ChartWindowFeatureBulkWriter::class.java)
        val coordinator = ChartWindowFeatureWriteCoordinator(writer, 1, bulkWriter, true)
        val entered = CountDownLatch(1)
        val overlapped = CountDownLatch(1)
        val release = CountDownLatch(1)
        val active = AtomicInteger()
        val peak = AtomicInteger()
        val persist = Answer { invocation: InvocationOnMock ->
            val running = active.incrementAndGet()
            peak.accumulateAndGet(running, IntBinaryOperator { a: Int, b: Int -> Math.max(a, b) })
            if (running > 1) overlapped.countDown()
            entered.countDown()
            try {
                check(release.await(5, TimeUnit.SECONDS)) { "Test timeout" }
                return@Answer 1L
            } finally {
                active.decrementAndGet()
            }
        }
        org.mockito.kotlin.whenever(writer.replaceAll(ArgumentMatchers.anyList<ChartWindowFeatureReplacement?>()))
            .thenAnswer(persist)
        org.mockito.kotlin.whenever(
            bulkWriter.replaceAll(
                ArgumentMatchers.anyList<MutableList<ChartWindowFeatureReplacement>?>(),
                ArgumentMatchers.anyInt()
            )
        ).thenAnswer(Answer { call: InvocationOnMock -> java.util.List.of<Long>(persist.answer(call)) })
        coordinator.openBatchSession().use { first ->
            coordinator.openBatchSession().use { second ->
                Executors.newSingleThreadExecutor().use { pool ->
                    val firstResult: CompletableFuture<Long> = first!!.submit(replacements)
                    first.flush()
                    try {
                        Assertions.assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue()
                        val secondResult: CompletableFuture<Long> = second!!.submit(replacements)
                        second.flush()
                        val synchronous: Future<Long?> =
                            pool.submit<Long?>(Callable { coordinator.replaceAll(replacements) })
                        Assertions.assertThat(overlapped.await(150, TimeUnit.MILLISECONDS)).isFalse()
                        release.countDown()
                        Assertions.assertThat(firstResult.get(5, TimeUnit.SECONDS)).isEqualTo(1)
                        Assertions.assertThat(secondResult.get(5, TimeUnit.SECONDS)).isEqualTo(1)
                        Assertions.assertThat(synchronous.get(5, TimeUnit.SECONDS)).isEqualTo(1)
                    } finally {
                        release.countDown()
                    }
                }
            }
        }
        Assertions.assertThat(peak.get()).isEqualTo(1)
        Mockito.verify<ChartWindowFeatureBulkWriter>(bulkWriter, Mockito.times(2)).replaceAll(
            ArgumentMatchers.anyList<MutableList<ChartWindowFeatureReplacement>?>(),
            org.mockito.kotlin.eq(100)
        )
        Mockito.verify<ChartWindowFeatureSymbolWriter>(writer).replaceAll(replacements)
    }

    @Test
    fun rejectsInvalidConcurrency() {
        for (limit in intArrayOf(0, -1, 65)) {
            Assertions.assertThatThrownBy(ThrowingCallable { ChartWindowFeatureWriteCoordinator(Mockito.mock(ChartWindowFeatureSymbolWriter::class.java), limit) })
                .isInstanceOf(IllegalArgumentException::class.java)
        }
    }
}
