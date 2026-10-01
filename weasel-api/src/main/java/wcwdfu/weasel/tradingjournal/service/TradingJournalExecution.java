package wcwdfu.weasel.tradingjournal.service;

import java.time.Instant;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.Claim;
import wcwdfu.weasel.tradingjournal.infra.TradingJournalJobRepository.ExecutionStoppedException;

@Component
public class TradingJournalExecution {

    private final TradingJournalJobRepository jobs;
    private final ThreadLocal<Claim> current = new ThreadLocal<>();
    private volatile boolean draining;

    public TradingJournalExecution(TradingJournalJobRepository jobs) {
        this.jobs = jobs;
    }

    @EventListener(ContextClosedEvent.class)
    public synchronized void beginDrain() {
        draining = true;
    }

    public boolean isDraining() { return draining; }

    public synchronized Optional<Claim> claimNext(String owner) {
        return draining ? Optional.empty() : jobs.claimNext(owner);
    }

    public void requireAccepting() {
        if (draining) throw new TradingJournalApiException(HttpStatus.SERVICE_UNAVAILABLE,
            "TRADING_SYNC_WORKER_DRAINING", "The server is shutting down. Retry on the active server.");
    }

    public void inJob(Claim job, Runnable action) {
        if (current.get() != null) throw new IllegalStateException("Nested trading journal execution.");
        current.set(job);
        try {
            check();
            action.run();
        } finally {
            current.remove();
        }
    }

    /** Check before each external request, including each pagination request. */
    public void check() {
        if (current.get() == null) return;
        if (draining || Thread.currentThread().isInterrupted()) throw new ExecutionStoppedException();
        write(() -> { });
    }

    public <T> T write(Supplier<T> action) {
        Claim job = current.get();
        return job == null ? action.get() : jobs.withOwnership(job, action);
    }

    public void write(Runnable action) {
        write(() -> { action.run(); return null; });
    }

    public void defer(Instant retryAt) {
        jobs.defer(current.get(), retryAt);
    }
}
