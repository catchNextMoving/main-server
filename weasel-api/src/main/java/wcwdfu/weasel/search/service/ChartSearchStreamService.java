package wcwdfu.weasel.search.service;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;
import wcwdfu.weasel.search.api.response.ChartSearchStreamSnapshot;
import wcwdfu.weasel.search.service.ChartSearchStreamConnectionRegistry.Lease;

@Service
public class ChartSearchStreamService {

    private static final Logger log = LoggerFactory.getLogger(ChartSearchStreamService.class);
    private static final String EVENT_NAME = "chart-search";

    private final ChartSearchQueryService queryService;
    private final ChartSearchRedisEventPublisher eventPublisher;
    private final ChartSearchStreamConnectionRegistry connectionRegistry;
    private final long timeoutMillis;
    private final long reconnectMillis;
    private final MeterRegistry meterRegistry;
    private final Object lifecycleMonitor = new Object();
    private final Map<SseEmitter, Timer.Sample> streamSamples = new ConcurrentHashMap<>();
    private final Map<StreamKey, Map<UUID, Connection>> connections = new ConcurrentHashMap<>();
    private boolean shuttingDown;

    public ChartSearchStreamService(
        ChartSearchQueryService queryService,
        ChartSearchRedisEventPublisher eventPublisher,
        ChartSearchStreamConnectionRegistry connectionRegistry,
        MeterRegistry meterRegistry,
        @Value("${app.chart-search.stream.timeout-millis:1800000}") long timeoutMillis,
        @Value("${app.chart-search.stream.reconnect-millis:3000}") long reconnectMillis
    ) {
        if (timeoutMillis <= 0) throw new IllegalArgumentException("SSE timeout must be positive.");
        if (reconnectMillis <= 0) throw new IllegalArgumentException("SSE reconnect delay must be positive.");
        this.queryService = queryService;
        this.eventPublisher = eventPublisher;
        this.connectionRegistry = connectionRegistry;
        this.meterRegistry = meterRegistry;
        Gauge.builder("weasel.search.sse.connections", streamSamples, Map::size)
            .description("SSE connections registered on this API instance, not unique users")
            .register(meterRegistry);
        this.timeoutMillis = timeoutMillis;
        this.reconnectMillis = reconnectMillis;
    }

    public SseEmitter subscribe(String googleSub, Long threadId, String lastEventId) {
        Long userId = queryService.threadOwnerId(googleSub, threadId);
        synchronized (lifecycleMonitor) {
            if (shuttingDown) throw restarting();
        }
        Lease lease = connectionRegistry.acquire(userId, lastEventId);
        Connection connection = new Connection(new StreamKey(userId, threadId), lease, createEmitter());
        connection.emitter.onCompletion(() -> close(connection));
        connection.emitter.onTimeout(() -> close(connection));
        connection.emitter.onError(ignored -> close(connection));

        try {
            synchronized (connection) {
                synchronized (lifecycleMonitor) {
                    if (shuttingDown) throw restarting();
                    connections.computeIfAbsent(connection.key, ignored -> new ConcurrentHashMap<>())
                        .put(lease.ownerToken(), connection);
                    streamSamples.put(connection.emitter, Timer.start(meterRegistry));
                }
                ChartSearchThreadSnapshot snapshot = queryService.threadSnapshot(googleSub, threadId);
                if (!connectionRegistry.renew(lease)) throw restarting();
                sendConnected(connection, threadId);
                sendSnapshot(connection, threadId, snapshot.requests());
            }
        } catch (IOException exception) {
            close(connection);
            throw restarting();
        } catch (RuntimeException exception) {
            close(connection);
            throw exception;
        }
        closeSupersededConnections(connection);
        return connection.emitter;
    }

    public void publish(Long userId, Long threadId, ChartSearchStreamEvent event) {
        ChartSearchRedisEventEnvelope envelope = new ChartSearchRedisEventEnvelope(userId, threadId, event);
        if (!eventPublisher.publish(envelope)) deliver(userId, threadId, event);
    }

    public void deliver(Long userId, Long threadId, ChartSearchStreamEvent event) {
        Map<UUID, Connection> threadConnections = connections.get(new StreamKey(userId, threadId));
        if (threadConnections == null) return;
        threadConnections.values().forEach(connection -> {
            synchronized (connection) {
                if (!canSend(connection)) return;
                try {
                    connection.emitter.send(SseEmitter.event()
                        .name(EVENT_NAME)
                        .id(connection.lease.eventId())
                        .data(event));
                } catch (IOException | RuntimeException exception) {
                    close(connection);
                }
            }
        });
    }

    private void sendConnected(Connection connection, Long threadId) throws IOException {
        connection.emitter.send(SseEmitter.event()
            .name("connected")
            .id(connection.lease.eventId())
            .reconnectTime(reconnectMillis)
            .data(Map.of("threadId", threadId)));
    }

    private void sendSnapshot(
        Connection connection,
        Long threadId,
        List<ChartSearchStatusResponse> requests
    ) throws IOException {
        connection.emitter.send(SseEmitter.event()
            .name("snapshot")
            .id(connection.lease.eventId())
            .data(new ChartSearchStreamSnapshot(threadId, Instant.now().getEpochSecond(), requests)));
    }

    @Scheduled(fixedDelayString = "${app.chart-search.stream.heartbeat-interval-millis:15000}")
    public void heartbeat() {
        snapshotConnections().forEach(connection -> {
            synchronized (connection) {
                if (!canSend(connection)) return;
                try {
                    connection.emitter.send(SseEmitter.event().comment("keepalive"));
                } catch (IOException | RuntimeException exception) {
                    close(connection);
                }
            }
        });
    }

    private boolean canSend(Connection connection) {
        if (connection.closed) return false;
        if (connectionRegistry.renew(connection.lease)) return true;
        close(connection);
        return false;
    }

    @EventListener(ContextClosedEvent.class)
    public void closeForShutdown() {
        List<Connection> active;
        synchronized (lifecycleMonitor) {
            shuttingDown = true;
            active = snapshotConnections();
        }
        active.forEach(connection -> {
            synchronized (connection) {
                if (connection.closed) return;
                try {
                    connection.emitter.send(SseEmitter.event()
                        .name("server-restarting")
                        .id(connection.lease.eventId())
                        .reconnectTime(reconnectMillis)
                        .data(Map.of("retryAfterMillis", reconnectMillis)));
                } catch (IOException | RuntimeException ignored) {
                } finally {
                    close(connection);
                }
            }
        });
    }

    private List<Connection> snapshotConnections() {
        List<Connection> active = new ArrayList<>();
        connections.values().forEach(threadConnections -> active.addAll(threadConnections.values()));
        return active;
    }

    private void close(Connection connection) {
        synchronized (connection) {
            if (connection.closed) return;
            connection.closed = true;
            Timer.Sample sample;
            synchronized (lifecycleMonitor) {
                Map<UUID, Connection> threadConnections = connections.get(connection.key);
                if (threadConnections != null) {
                    threadConnections.remove(connection.lease.ownerToken(), connection);
                    if (threadConnections.isEmpty()) connections.remove(connection.key);
                }
                sample = streamSamples.remove(connection.emitter);
            }

            try {
                if (sample != null) sample.stop(meterRegistry.timer("weasel.search.sse.duration"));
            } catch (RuntimeException exception) {
                log.warn(
                    "Failed to record chart search SSE duration. userId={}, threadId={}",
                    connection.key.userId(), connection.key.threadId(), exception
                );
            }
            try {
                connection.emitter.complete();
            } catch (RuntimeException exception) {
                log.debug(
                    "Chart search SSE emitter was already unavailable while closing. userId={}, threadId={}",
                    connection.key.userId(), connection.key.threadId(), exception
                );
            }
            try {
                connectionRegistry.release(connection.lease);
            } catch (RuntimeException exception) {
                log.warn("Failed to release chart search SSE lease. userId={}", connection.key.userId(), exception);
            }
        }
    }

    SseEmitter createEmitter() {
        return new SseEmitter(timeoutMillis);
    }

    private void closeSupersededConnections(Connection replacement) {
        // Do not hold the replacement lock while waiting for another connection's send to finish.
        snapshotConnections().stream()
            .filter(previous -> previous != replacement
                && previous.lease.userId().equals(replacement.lease.userId())
                && previous.lease.connectionId().equals(replacement.lease.connectionId()))
            .forEach(previous -> {
                synchronized (previous) {
                    if (!previous.closed && !connectionRegistry.renew(previous.lease)) close(previous);
                }
            });
    }

    private ChatApiException restarting() {
        return new ChatApiException(
            HttpStatus.SERVICE_UNAVAILABLE,
            "SSE_CONNECTION_UNAVAILABLE",
            "Live search updates are reconnecting. Please try again.",
            Map.of("retryAfterSeconds", (reconnectMillis + 999) / 1000)
        );
    }

    private record StreamKey(Long userId, Long threadId) {
    }

    private static final class Connection {
        private final StreamKey key;
        private final Lease lease;
        private final SseEmitter emitter;
        private boolean closed;

        private Connection(StreamKey key, Lease lease, SseEmitter emitter) {
            this.key = key;
            this.lease = lease;
            this.emitter = emitter;
        }
    }
}
