package wcwdfu.weasel.tradingjournal.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import wcwdfu.weasel.tradingjournal.config.TradingJournalAsyncConfig;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim;

@Tag("medium")
class TradingJournalShutdownIntegrationTest {

    @Test
    void springCloseDrainsBeforeExecutorShutdownAndSavesTheInFlightResponse() throws Exception {
        var jobs = mock(TradingJournalJobRepository.class);
        var execution = new TradingJournalExecution(jobs);
        var sync = mock(TradingJournalSyncService.class);
        var claim = new Claim(UUID.randomUUID(), 9, 7, "INITIAL", Instant.now(), "blue", UUID.randomUUID());
        when(jobs.claimNext(anyString())).thenReturn(Optional.of(claim));
        when(jobs.withOwnership(any(), any())).thenAnswer(invocation ->
            invocation.getArgument(1, java.util.function.Supplier.class).get());
        var entered = new CountDownLatch(1);
        var returned = new CountDownLatch(1);
        var saved = new AtomicBoolean();
        doAnswer(invocation -> {
            entered.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (!execution.isDraining() && System.nanoTime() < deadline) Thread.sleep(5);
            assertThat(execution.isDraining()).isTrue();
            execution.write(() -> saved.set(true));
            try {
                execution.check();
            } finally {
                returned.countDown();
            }
            return null;
        }).when(sync).run(any());

        try (var context = new AnnotationConfigApplicationContext()) {
            context.registerBean("tradingJournalJobRepository", TradingJournalJobRepository.class, () -> jobs);
            context.registerBean("tradingJournalExecution", TradingJournalExecution.class, () -> execution);
            context.register(TradingJournalAsyncConfig.class);
            context.refresh();
            var executor = context.getBean("tradingJournalTaskExecutor", ThreadPoolTaskExecutor.class);
            assertThat(executor.getThreadPoolExecutor().getQueue()).isInstanceOf(java.util.concurrent.SynchronousQueue.class);
            var worker = new TradingJournalWorker(jobs, execution, sync, executor);
            worker.dispatch();
            assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
            context.close();
            assertThat(returned.await(1, TimeUnit.SECONDS)).isTrue();
            assertThat(saved).isTrue();
            verify(jobs).release(claim);
            assertThat(executor.getThreadPoolExecutor().isTerminated()).isTrue();
        }
    }
}
