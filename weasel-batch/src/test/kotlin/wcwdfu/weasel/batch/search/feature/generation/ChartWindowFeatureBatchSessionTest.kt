package wcwdfu.weasel.batch.search.feature.generation

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import java.util.*
import java.util.concurrent.*
import java.util.function.BiFunction

class ChartWindowFeatureBatchSessionTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun waitsForCommittedGroupAndFlushesPartialTail() {
        val writer: ChartWindowFeatureBulkWriter =
            Mockito.mock<ChartWindowFeatureBulkWriter>(ChartWindowFeatureBulkWriter::class.java)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        org.mockito.kotlin.whenever(
            writer.replaceAll(
                org.mockito.kotlin.anyOrNull<MutableList<MutableList<ChartWindowFeatureReplacement>>>(),
                ArgumentMatchers.anyInt()
            )
        ).thenAnswer(Answer { call: InvocationOnMock ->
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS)) { "Test timeout" }
            val requests = call.getArgument<MutableList<*>?>(0)
            requests.stream().map<Long> { ignored: Any? -> 7L }.toList()
        })
        ChartWindowFeatureBatchSession(BiFunction { requests: MutableList<MutableList<ChartWindowFeatureReplacement>>?, insertRows: Int ->
            writer.replaceAll(
                requests!!,
                insertRows
            )!!
        }, 1, 2, 100).use { batch ->
            val first: CompletableFuture<Long> = batch.submit(plan())
            Assertions.assertThat<Long?>(first).isNotDone()
            val second: CompletableFuture<Long> = batch.submit(plan())
            try {
                Assertions.assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue()
                Assertions.assertThat<Long?>(first).isNotDone()
                Assertions.assertThat<Long?>(second).isNotDone()
            } finally {
                release.countDown()
            }
            Assertions.assertThat(first.get(5, TimeUnit.SECONDS)).isEqualTo(7)
            Assertions.assertThat(second.get(5, TimeUnit.SECONDS)).isEqualTo(7)
            val tail: CompletableFuture<Long> = batch.submit(plan())
            Assertions.assertThat<Long?>(tail).isNotDone()
            batch.flush()
            Assertions.assertThat(tail.get(5, TimeUnit.SECONDS)).isEqualTo(7)
        }
    }

    @Test
    fun groupFailureReachesEverySymbolAndFollowingGroupCanProceed() {
        val writer: ChartWindowFeatureBulkWriter =
            Mockito.mock<ChartWindowFeatureBulkWriter>(ChartWindowFeatureBulkWriter::class.java)
        org.mockito.kotlin.whenever(
            writer.replaceAll(
                org.mockito.kotlin.anyOrNull<MutableList<MutableList<ChartWindowFeatureReplacement>>>(),
                ArgumentMatchers.anyInt()
            )
        ).thenThrow(
            IllegalStateException("rollback")
        )
            .thenReturn(mutableListOf<Long>(1L))
        ChartWindowFeatureBatchSession(BiFunction { requests: MutableList<MutableList<ChartWindowFeatureReplacement>>?, insertRows: Int ->
            writer.replaceAll(
                requests!!,
                insertRows
            )!!
        }, 1, 2, 100).use { batch ->
            val first: CompletableFuture<Long> = batch.submit(plan())
            val second: CompletableFuture<Long> = batch.submit(plan())
            Assertions.assertThatThrownBy(ThrowingCallable { first.join() }).hasRootCauseMessage("rollback")
            Assertions.assertThatThrownBy(ThrowingCallable { second.join() }).hasRootCauseMessage("rollback")
            val retry: CompletableFuture<Long> = batch.submit(plan())
            batch.flush()
            Assertions.assertThat(retry.join()).isEqualTo(1)
        }
    }

    @Test
    fun closeDrainsAcceptedTailAndRejectsNewWrites() {
        val writer: ChartWindowFeatureBulkWriter =
            Mockito.mock<ChartWindowFeatureBulkWriter>(ChartWindowFeatureBulkWriter::class.java)
        org.mockito.kotlin.whenever(
            writer.replaceAll(
                org.mockito.kotlin.anyOrNull<MutableList<MutableList<ChartWindowFeatureReplacement>>>(),
                ArgumentMatchers.anyInt()
            )
        ).thenReturn(mutableListOf<Long>(1L))
        val batch =
            ChartWindowFeatureBatchSession(BiFunction { requests: MutableList<MutableList<ChartWindowFeatureReplacement>>?, insertRows: Int ->
                writer.replaceAll(
                    requests!!,
                    insertRows
                )!!
            }, 1, 128, 100)
        Assertions.assertThat(batch.submit(mutableListOf<ChartWindowFeatureReplacement>()).join()).isZero()
        val pending = batch.submit(plan())
        batch.close()
        Assertions.assertThat(pending.join()).isEqualTo(1)
        Assertions.assertThatThrownBy(ThrowingCallable { batch.submit(plan()) })
            .isInstanceOf(IllegalStateException::class.java)
        Assertions.assertThatThrownBy(ThrowingCallable { batch.submit(mutableListOf<ChartWindowFeatureReplacement>()) })
            .isInstanceOf(
                IllegalStateException::class.java
            )
        Mockito.verify<ChartWindowFeatureBulkWriter>(writer)
            .replaceAll(java.util.List.of<MutableList<ChartWindowFeatureReplacement>?>(plan()), 100)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun invalidSubmissionsDoNotConsumeCapacity() {
        val writer: ChartWindowFeatureBulkWriter =
            Mockito.mock<ChartWindowFeatureBulkWriter>(ChartWindowFeatureBulkWriter::class.java)
        org.mockito.kotlin.whenever(
            writer.replaceAll(
                org.mockito.kotlin.anyOrNull<MutableList<MutableList<ChartWindowFeatureReplacement>>>(),
                ArgumentMatchers.anyInt()
            )
        ).thenReturn(mutableListOf<Long>(1L))
        ChartWindowFeatureBatchSession(BiFunction { requests: MutableList<MutableList<ChartWindowFeatureReplacement>>?, insertRows: Int ->
            writer.replaceAll(
                requests!!,
                insertRows
            )!!
        }, 1, 1, 100).use { batch ->
            for (attempt in 0..2) {
                Assertions.assertThatThrownBy(ThrowingCallable {
                    batch.submit(
                        Arrays.asList<ChartWindowFeatureReplacement?>(
                            null as ChartWindowFeatureReplacement?
                        )
                    )
                })
                    .isInstanceOf(NullPointerException::class.java)
            }
            Assertions.assertThat(batch.submit(plan()).get(5, TimeUnit.SECONDS)).isEqualTo(1)
        }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun everyCloseCallerWaitsForAcceptedWrites() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val batch =
            ChartWindowFeatureBatchSession(BiFunction { requests: MutableList<MutableList<ChartWindowFeatureReplacement>>?, rows: Int ->
                entered.countDown()
                try {
                    check(release.await(5, TimeUnit.SECONDS)) { "Test timeout" }
                } catch (failure: InterruptedException) {
                    throw IllegalStateException(failure)
                }
                mutableListOf<Long>(1L)
            }, 1, 128, 100)
        val pending = batch.submit(plan())
        try {
            Executors.newFixedThreadPool(2).use { pool ->
                val first: Future<*> = pool.submit(Runnable { batch.close() })
                try {
                    Assertions.assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue()
                    val second: Future<*> = pool.submit(Runnable { batch.close() })
                    Assertions.assertThatThrownBy(ThrowingCallable { second.get(150, TimeUnit.MILLISECONDS) })
                        .isInstanceOf(TimeoutException::class.java)
                    release.countDown()
                    second.get(5, TimeUnit.SECONDS)
                    first.get(5, TimeUnit.SECONDS)
                    Assertions.assertThat(pending.join()).isEqualTo(1)
                } finally {
                    release.countDown()
                }
            }
        } finally {
            batch.close()
        }
    }

    private fun plan(): MutableList<ChartWindowFeatureReplacement> {
        return java.util.List.of<ChartWindowFeatureReplacement>(
            ChartWindowFeatureReplacement(
                12,
                1,
                "1h",
                "chart-window-v1",
                null,
                mutableListOf<ChartWindowFeatureRow>()
            )
        )
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun measuredWritesIncludeGateWaitAndShareOnlyTheGroupWriteDuration() {
        val gate = Semaphore(0)
        val writer: ChartWindowFeatureBulkWriter =
            Mockito.mock<ChartWindowFeatureBulkWriter>(ChartWindowFeatureBulkWriter::class.java)
        org.mockito.kotlin.whenever(
            writer.replaceAll(
                org.mockito.kotlin.anyOrNull<MutableList<MutableList<ChartWindowFeatureReplacement>>>(),
                ArgumentMatchers.anyInt()
            )
        ).thenReturn(mutableListOf<Long>(3L, 4L))
        ChartWindowFeatureBatchSession(BiFunction { requests: MutableList<MutableList<ChartWindowFeatureReplacement>>?, insertRows: Int ->
            writer.replaceAll(
                requests!!,
                insertRows
            )!!
        }, 1, 2, 100, gate).use { batch ->
            val first: CompletableFuture<ChartWindowFeatureWriteResult> = batch.submitMeasured(plan())
            val second: CompletableFuture<ChartWindowFeatureWriteResult> = batch.submitMeasured(plan())
            try {
                Assertions.assertThatThrownBy(ThrowingCallable { first.get(30, TimeUnit.MILLISECONDS) })
                    .isInstanceOf(TimeoutException::class.java)
                Mockito.verifyNoInteractions(writer)
            } finally {
                gate.release()
            }
            val a = first.get(5, TimeUnit.SECONDS)
            val b = second.get(5, TimeUnit.SECONDS)
            Assertions.assertThat(a.affectedRows).isEqualTo(3)
            Assertions.assertThat(b.affectedRows).isEqualTo(4)
            Assertions.assertThat(a.queueNanos).isGreaterThanOrEqualTo(TimeUnit.MILLISECONDS.toNanos(30))
            Assertions.assertThat(a.writeNanos).isEqualTo(b.writeNanos).isNotNegative()
            Assertions.assertThat(a.queueNanos).isGreaterThanOrEqualTo(b.queueNanos)
        }
    }
}
