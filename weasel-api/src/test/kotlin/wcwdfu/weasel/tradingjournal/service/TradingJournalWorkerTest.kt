package wcwdfu.weasel.tradingjournal.service

import java.util.Optional
import java.util.UUID

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers
import org.mockito.Mockito
import org.mockito.invocation.InvocationOnMock
import org.mockito.stubbing.Answer
import org.springframework.core.task.TaskExecutor
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.ExecutionStoppedException
import java.time.Instant
import java.util.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.function.Consumer
import java.util.function.Supplier

class TradingJournalWorkerTest {
    private val jobs: TradingJournalJobRepository =
        Mockito.mock<TradingJournalJobRepository>(TradingJournalJobRepository::class.java)
    private val execution = TradingJournalExecution(jobs)
    private val sync: TradingJournalSyncService? =
        Mockito.mock<TradingJournalSyncService>(TradingJournalSyncService::class.java)
    private val task = AtomicReference<Runnable>()
    private val worker =
        TradingJournalWorker(jobs, execution, sync!!, TaskExecutor { newValue: Runnable -> task.set(newValue) })
    private val claim = Claim(UUID.randomUUID(), 9, 7, "INITIAL", Instant.now(), "blue", UUID.randomUUID())

    @Test
    fun claimsOnlyInsideTheAvailableWorkerAndDoesNotBuildAMemoryBacklog() {
        org.mockito.kotlin.whenever(jobs.claimNext(ArgumentMatchers.anyString()))
            .thenReturn(Optional.of<Claim>(claim))
        worker.dispatch()
        val first = task.get()
        worker.dispatch()
        Assertions.assertThat<Runnable?>(task.get()).isSameAs(first)
        Mockito.verify<TradingJournalJobRepository>(jobs, Mockito.never()).claimNext(ArgumentMatchers.anyString())
        first.run()
        Mockito.verify<TradingJournalJobRepository>(jobs).claimNext(ArgumentMatchers.anyString())
        Mockito.verify<TradingJournalSyncService>(sync).run(claim)
        Mockito.verify<TradingJournalJobRepository>(jobs).release(claim)
        worker.dispatch()
        Assertions.assertThat<Runnable?>(task.get()).isNotSameAs(first)
    }

    @Test
    fun closeBetweenDispatchAndExecutionPreventsAnyClaim() {
        worker.dispatch()
        execution.beginDrain()
        task.get().run()
        worker.dispatch()
        Mockito.verify<TradingJournalJobRepository>(jobs, Mockito.never()).claimNext(ArgumentMatchers.anyString())
        Mockito.verify<TradingJournalSyncService>(sync, Mockito.never()).run(org.mockito.kotlin.anyOrNull<Claim>())
    }

    @Test
    fun drainDuringExecutionReturnsTheCurrentJobWithoutFailingIt() {
        org.mockito.kotlin.whenever(jobs.claimNext(ArgumentMatchers.anyString()))
            .thenReturn(Optional.of<Claim>(claim))
        Mockito.doAnswer(Answer { invocation: InvocationOnMock ->
            execution.beginDrain()
            execution.check()
            null
        }).`when`<TradingJournalSyncService?>(sync).run(claim)
        worker.dispatch()
        task.get().run()
        Mockito.verify<TradingJournalJobRepository>(jobs).release(claim)
        worker.dispatch()
        Mockito.verify<TradingJournalJobRepository>(jobs, Mockito.times(1)).claimNext(ArgumentMatchers.anyString())
    }

    @Test
    fun lostOwnershipStopsBeforeCallingTheSyncAndCannotReturnAnotherOwnersJob() {
        org.mockito.kotlin.whenever(jobs.claimNext(ArgumentMatchers.anyString()))
            .thenReturn(Optional.of<Claim>(claim))
        org.mockito.kotlin.whenever(
            jobs.withOwnership<Any?>(
                org.mockito.kotlin.anyOrNull<Claim>(),
                org.mockito.kotlin.anyOrNull<Supplier<Any?>>()
            )
        ).thenThrow(ExecutionStoppedException())
        worker.dispatch()
        task.get().run()
        Mockito.verify<TradingJournalSyncService>(sync, Mockito.never()).run(org.mockito.kotlin.anyOrNull<Claim>())
        Mockito.verify<TradingJournalJobRepository>(jobs)
            .release(claim) // The repository release is token-conditional.
    }

    @Test
    fun infrastructureFailureReturnsTheJobAndAllowsAnotherDispatch() {
        org.mockito.kotlin.whenever(jobs.claimNext(ArgumentMatchers.anyString()))
            .thenReturn(Optional.of<Claim>(claim))
        Mockito.doAnswer(Answer { invocation: InvocationOnMock -> throw IllegalStateException("DB unavailable") })
            .`when`<TradingJournalSyncService?>(sync).run(claim)
        worker.dispatch()
        task.get().run()
        Mockito.verify<TradingJournalJobRepository>(jobs).release(claim)
        Mockito.verify<TradingJournalJobRepository>(jobs)
            .defer(org.mockito.kotlin.eq(claim), org.mockito.kotlin.anyOrNull<Instant>())
        val first = task.get()
        worker.dispatch()
        Assertions.assertThat<Runnable?>(task.get()).isNotSameAs(first)
    }

    @Test
    fun drainStillAllowsTheInFlightResponseToBeSavedButPreventsTheNextRequest() {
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
        val saved = AtomicBoolean()
        execution.inJob(claim, Runnable {
            execution.beginDrain()
            execution.write(Runnable { saved.set(true) })
            Assertions.assertThatThrownBy(ThrowingCallable { execution.check() })
                .isInstanceOf(ExecutionStoppedException::class.java)
        })
        Assertions.assertThat(saved).isTrue()
        Assertions.assertThatThrownBy(ThrowingCallable { execution.requireAccepting() })
            .isInstanceOfSatisfying<TradingJournalApiException?>(
                TradingJournalApiException::class.java,
                Consumer { exception: TradingJournalApiException ->
                    Assertions.assertThat(exception.code).isEqualTo("TRADING_SYNC_WORKER_DRAINING")
                })
    }
}
