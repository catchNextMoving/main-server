package wcwdfu.weasel.search.service;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchRequestStatus;

@Component
public class ChartSearchMetrics {

    private final Map<ChartSearchRequestStatus, Timer> completionTimers =
        new EnumMap<>(ChartSearchRequestStatus.class);

    public ChartSearchMetrics(MeterRegistry registry) {
        for (ChartSearchRequestStatus outcome : new ChartSearchRequestStatus[] {
            ChartSearchRequestStatus.SUCCEEDED, ChartSearchRequestStatus.FAILED,
            ChartSearchRequestStatus.NEEDS_INPUT
        }) {
            completionTimers.put(outcome, Timer.builder("weasel.search.completion")
                .description("Request creation to committed outcome, including queue wait and retries")
                .tag("outcome", outcome.name())
                .register(registry));
        }
    }

    // Called only by a locked state transition, never by stream delivery/replay.
    public void recordOutcomeAfterCommit(ChartSearchRequest request) {
        Timer timer = completionTimers.get(request.getStatus());
        if (timer == null || request.getCreatedAt() == null) return;
        Instant endedAt = request.getCompletedAt() == null ? Instant.now() : request.getCompletedAt();
        Duration duration = Duration.between(request.getCreatedAt(), endedAt);
        if (duration.isNegative()) return;
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            timer.record(duration);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                timer.record(duration);
            }
        });
    }
}
