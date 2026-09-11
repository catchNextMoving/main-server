package wcwdfu.weasel.search.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class ChartSearchStreamConnectionProperties {

    private final int maxConnections;
    private final long leaseMillis;
    private final String namespace;

    public ChartSearchStreamConnectionProperties(
        @Value("${app.chart-search.stream.max-connections-per-user:4}") int maxConnections,
        @Value("${app.chart-search.stream.connection-lease-millis:60000}") long leaseMillis,
        @Value("${app.chart-search.stream.connection-namespace:weasel:chart-search:connections}") String namespace,
        @Value("${app.chart-search.stream.heartbeat-interval-millis:15000}") long heartbeatMillis
    ) {
        if (maxConnections < 1) throw new IllegalArgumentException("SSE connection limit must be positive.");
        if (heartbeatMillis <= 0 || heartbeatMillis >= leaseMillis) {
            throw new IllegalArgumentException("SSE heartbeat interval must be positive and shorter than the lease.");
        }
        if (namespace == null || namespace.isBlank()) {
            throw new IllegalArgumentException("SSE connection namespace must not be blank.");
        }
        this.maxConnections = maxConnections;
        this.leaseMillis = leaseMillis;
        this.namespace = namespace;
    }

    public int maxConnections() { return maxConnections; }

    public long leaseMillis() { return leaseMillis; }

    public String namespace() { return namespace; }
}
