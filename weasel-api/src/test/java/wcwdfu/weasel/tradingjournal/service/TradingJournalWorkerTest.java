package wcwdfu.weasel.tradingjournal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.ExecutionStoppedException;

class TradingJournalWorkerTest {

    private final TradingJournalJobRepository jobs = mock(TradingJournalJobRepository.class);
    private final TradingJournalExecution execution = new TradingJournalExecution(jobs);
    private final TradingJournalSyncService sync = mock(TradingJournalSyncService.class);
    private final AtomicReference<Runnable> task = new AtomicReference<>();
    private final TradingJournalWorker worker = new TradingJournalWorker(jobs, execution, sync, task::set);
    private final Claim claim = new Claim(UUID.randomUUID(), 9, 7, "INITIAL", Instant.now(), "blue", UUID.randomUUID());

    @Test
    void claimsOnlyInsideTheAvailableWorkerAndDoesNotBuildAMemoryBacklog() {
        when(jobs.claimNext(anyString())).thenReturn(Optional.of(claim));
        worker.dispatch();
        Runnable first = task.get();
        worker.dispatch();
        assertThat(task.get()).isSameAs(first);
        verify(jobs, never()).claimNext(anyString());
        first.run();
        verify(jobs).claimNext(anyString());
        verify(sync).run(claim);
        verify(jobs).release(claim);
        worker.dispatch();
        assertThat(task.get()).isNotSameAs(first);
    }

    @Test
    void closeBetweenDispatchAndExecutionPreventsAnyClaim() {
        worker.dispatch();
        execution.beginDrain();
        task.get().run();
        worker.dispatch();
        verify(jobs, never()).claimNext(anyString());
        verify(sync, never()).run(any());
    }

    @Test
    void drainDuringExecutionReturnsTheCurrentJobWithoutFailingIt() {
        when(jobs.claimNext(anyString())).thenReturn(Optional.of(claim));
        doAnswer(invocation -> {
            execution.beginDrain();
            execution.check();
            return null;
        }).when(sync).run(claim);
        worker.dispatch();
        task.get().run();
        verify(jobs).release(claim);
        worker.dispatch();
        verify(jobs, times(1)).claimNext(anyString());
    }

    @Test
    void lostOwnershipStopsBeforeCallingTheSyncAndCannotReturnAnotherOwnersJob() {
        when(jobs.claimNext(anyString())).thenReturn(Optional.of(claim));
        when(jobs.withOwnership(any(), any())).thenThrow(new ExecutionStoppedException());
        worker.dispatch();
        task.get().run();
        verify(sync, never()).run(any());
        verify(jobs).release(claim); // The repository release is token-conditional.
    }

    @Test
    void infrastructureFailureReturnsTheJobAndAllowsAnotherDispatch() {
        when(jobs.claimNext(anyString())).thenReturn(Optional.of(claim));
        doAnswer(invocation -> { throw new IllegalStateException("DB unavailable"); }).when(sync).run(claim);
        worker.dispatch();
        task.get().run();
        verify(jobs).release(claim);
        verify(jobs).defer(org.mockito.ArgumentMatchers.eq(claim), any());
        Runnable first = task.get();
        worker.dispatch();
        assertThat(task.get()).isNotSameAs(first);
    }

    @Test
    void drainStillAllowsTheInFlightResponseToBeSavedButPreventsTheNextRequest() {
        when(jobs.withOwnership(any(), any())).thenAnswer(invocation ->
            invocation.getArgument(1, java.util.function.Supplier.class).get());
        var saved = new java.util.concurrent.atomic.AtomicBoolean();
        execution.inJob(claim, () -> {
            execution.beginDrain();
            execution.write(() -> saved.set(true));
            assertThatThrownBy(execution::check).isInstanceOf(ExecutionStoppedException.class);
        });
        assertThat(saved).isTrue();
        assertThatThrownBy(execution::requireAccepting).isInstanceOfSatisfying(TradingJournalApiException.class,
            exception -> assertThat(exception.getCode()).isEqualTo("TRADING_SYNC_WORKER_DRAINING"));
    }
}
