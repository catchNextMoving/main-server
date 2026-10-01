package wcwdfu.weasel.tradingjournal.service;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.ExecutionStoppedException;

@Component
public class TradingJournalWorker {

    private static final Logger log = LoggerFactory.getLogger(TradingJournalWorker.class);
    private final TradingJournalJobRepository jobs;
    private final TradingJournalExecution execution;
    private final TradingJournalSyncService sync;
    private final TaskExecutor executor;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final String owner = UUID.randomUUID().toString();

    public TradingJournalWorker(TradingJournalJobRepository jobs, TradingJournalExecution execution,
        TradingJournalSyncService sync, @Qualifier("tradingJournalTaskExecutor") TaskExecutor executor) {
        this.jobs = jobs;
        this.execution = execution;
        this.sync = sync;
        this.executor = executor;
    }

    @Scheduled(fixedDelayString = "${app.trading-journal.worker-poll-interval:1000}")
    public void dispatch() {
        if (execution.isDraining() || !busy.compareAndSet(false, true)) return;
        try {
            executor.execute(this::work);
        } catch (RejectedExecutionException exception) {
            busy.set(false); // No DB job has been claimed yet.
        }
    }

    private void work() {
        try {
            if (execution.isDraining()) return;
            execution.claimNext(owner).ifPresent(job -> {
                try {
                    execution.inJob(job, () -> sync.run(job));
                } catch (ExecutionStoppedException exception) {
                    log.info("Trading journal execution returned or ownership lost. syncId={}", job.id());
                } catch (RuntimeException exception) {
                    // Infrastructure failures preserve progress and retry instead of stranding RUNNING.
                    log.error("Trading journal worker interrupted. syncId={} exceptionType={}",
                        job.id(), exception.getClass().getName());
                    try {
                        jobs.defer(job, Instant.now().plusSeconds(10));
                    } catch (RuntimeException deferFailure) {
                        log.warn("Trading journal retry scheduling deferred to lease recovery. syncId={}", job.id());
                    }
                } finally {
                    jobs.release(job);
                }
            });
        } finally {
            busy.set(false);
        }
    }
}
