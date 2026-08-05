package wcwdfu.weasel.search.config;

import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ChartSearchExecutionProperties {

    private final Duration executionLease;
    private final int recoveryBatchSize;

    public ChartSearchExecutionProperties(
        @Value("${app.chart-search.execution-lease-seconds:120}") long executionLeaseSeconds,
        @Value("${app.chart-search.recovery-batch-size:100}") int recoveryBatchSize
    ) {
        if (executionLeaseSeconds < 1) {
            throw new IllegalArgumentException("Chart search execution lease must be positive.");
        }
        if (recoveryBatchSize < 1) {
            throw new IllegalArgumentException("Chart search recovery batch size must be positive.");
        }
        this.executionLease = Duration.ofSeconds(executionLeaseSeconds);
        this.recoveryBatchSize = recoveryBatchSize;
    }

    public Instant leaseExpiresAt(Instant now) {
        return now.plus(executionLease);
    }

    public int recoveryBatchSize() {
        return recoveryBatchSize;
    }
}
