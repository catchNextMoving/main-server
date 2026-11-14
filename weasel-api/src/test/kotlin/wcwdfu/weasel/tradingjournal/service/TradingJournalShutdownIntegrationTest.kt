package wcwdfu.weasel.tradingjournal.service

import java.util.Optional
import java.util.UUID

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import wcwdfu.weasel.tradingjournal.config.TradingJournalAsyncConfig
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim
import java.time.Instant
import java.util.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Supplier

@Tag("medium")
class TradingJournalShutdownIntegrationTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun springCloseDrainsBeforeExecutorShutdownAndSavesTheInFlightResponse() {
        val jobs: TradingJournalJobRepository =
            Mockito.mock<TradingJournalJobRepository>(TradingJournalJobRepository::class.java)
        val execution = TradingJournalExecution(jobs)
        val sync: TradingJournalSyncService? =
            Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java)
        val claim = Claim(UUID.randomUUID(), 9, 7, "INITIAL", Instant.now(), "blue", UUID.randomUUID())
        org.mockito.kotlin.whenever(jobs.claimNext(ArgumentMatchers.anyString()))
            .thenReturn(Optional.of<Claim>(claim))
        org.mockito.kotlin.whenever(
            jobs.withOwnership<Any?>(
                org.mockito.kotlin.anyOrNull<Claim>(),
                org.mockito.kotlin.anyOrNull<Supplier<Any?>>()
            )
        ).thenAnswer(Answer { invocation: InvocationOnMock ->
            invocation.getArgument<Supplier<*>?>(
                1,
                Supplier::class.java
            ).get()
        })
        val entered = CountDownLatch(1)
        val returned = CountDownLatch(1)
        val saved = AtomicBoolean()
        Mockito.doAnswer(Answer { invocation: InvocationOnMock ->
            entered.countDown()
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (!execution.isDraining && System.nanoTime() < deadline) Thread.sleep(5)
            Assertions.assertThat(execution.isDraining).isTrue()
            execution.write(Runnable { saved.set(true) })
            try { execution.check() } finally {
                returned.countDown()
            }
            null
        }).`when`<TradingJournalSyncService?>(sync).run(org.mockito.kotlin.anyOrNull<Claim>())

        AnnotationConfigApplicationContext().use { context ->
            context.registerBean<TradingJournalJobRepository>(
                "tradingJournalJobRepository",
                TradingJournalJobRepository::class.java,
                Supplier { jobs })
            context.registerBean<TradingJournalExecution>(
                "tradingJournalExecution",
                TradingJournalExecution::class.java,
                Supplier { execution })
            context.register(TradingJournalAsyncConfig::class.java)
            context.refresh()
            val executor: ThreadPoolTaskExecutor = context.getBean<ThreadPoolTaskExecutor>(
                "tradingJournalTaskExecutor",
                ThreadPoolTaskExecutor::class.java
            )
            Assertions.assertThat<Runnable?>(executor.getThreadPoolExecutor().getQueue())
                .isInstanceOf(SynchronousQueue::class.java)
            val worker = TradingJournalWorker(jobs, execution, sync!!, executor)
            worker.dispatch()
            Assertions.assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue()
            context.close()
            Assertions.assertThat(returned.await(1, TimeUnit.SECONDS)).isTrue()
            Assertions.assertThat(saved).isTrue()
            Mockito.verify<TradingJournalJobRepository>(jobs).release(claim)
            Assertions.assertThat(executor.getThreadPoolExecutor().isTerminated()).isTrue()
        }
    }
}
