package wcwdfu.weasel.search.service;

import java.io.IOException;
import java.time.Instant;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;
import wcwdfu.weasel.search.api.response.ChartSearchStreamSnapshot;

@Service
public class ChartSearchStreamService {

    private static final String EVENT_NAME = "chart-search";

    private final ChartSearchQueryService queryService;
    private final ChartSearchRedisEventPublisher eventPublisher;
    private final long timeoutMillis;
    private final long reconnectMillis;
    private final MeterRegistry meterRegistry;
    private final Map<SseEmitter, Timer.Sample> streamSamples = new ConcurrentHashMap<>();
    private final Map<StreamKey, CopyOnWriteArrayList<SseEmitter>> emitters = new ConcurrentHashMap<>();

    public ChartSearchStreamService(
        ChartSearchQueryService queryService,
        ChartSearchRedisEventPublisher eventPublisher,
        MeterRegistry meterRegistry,
        @Value("${app.chart-search.stream.timeout-millis:1800000}") long timeoutMillis,
        @Value("${app.chart-search.stream.reconnect-millis:3000}") long reconnectMillis
    ) {
        if (timeoutMillis <= 0) throw new IllegalArgumentException("SSE timeout must be positive.");
        if (reconnectMillis <= 0) throw new IllegalArgumentException("SSE reconnect delay must be positive.");
        this.queryService = queryService;
        this.eventPublisher = eventPublisher;
        this.meterRegistry = meterRegistry;
        Gauge.builder("weasel.search.sse.connections", streamSamples, Map::size)
            .description("SSE connections registered on this API instance, not unique users")
            .register(meterRegistry);
        this.timeoutMillis = timeoutMillis;
        this.reconnectMillis = reconnectMillis;
    }

    public SseEmitter subscribe(String googleSub, Long threadId) {
        Long userId = queryService.threadOwnerId(googleSub, threadId);
        SseEmitter emitter = new SseEmitter(timeoutMillis);
        StreamKey key = new StreamKey(userId, threadId);
        emitter.onCompletion(() -> remove(key, emitter));
        emitter.onTimeout(() -> remove(key, emitter));
        emitter.onError(ignored -> remove(key, emitter));
        synchronized (emitter) {
            emitters.compute(key, (ignored, current) -> {
                CopyOnWriteArrayList<SseEmitter> connections = current == null ? new CopyOnWriteArrayList<>() : current;
                connections.add(emitter);
                return connections;
            });
            streamSamples.put(emitter, Timer.start(meterRegistry));
            try {
                ChartSearchThreadSnapshot snapshot = queryService.threadSnapshot(googleSub, threadId);
                sendConnected(emitter, threadId);
                sendSnapshot(emitter, threadId, snapshot.requests());
            } catch (RuntimeException exception) {
                remove(key, emitter);
                throw exception;
            }
        }
        return emitter;
    }

    public void publish(Long userId, Long threadId, ChartSearchStreamEvent event) {
        ChartSearchRedisEventEnvelope envelope = new ChartSearchRedisEventEnvelope(userId, threadId, event);
        if (!eventPublisher.publish(envelope)) deliver(userId, threadId, event);
    }

    public void deliver(Long userId, Long threadId, ChartSearchStreamEvent event) {
        StreamKey key = new StreamKey(userId, threadId);
        List<SseEmitter> threadEmitters = emitters.get(key);
        if (threadEmitters == null || threadEmitters.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : threadEmitters) {
            synchronized (emitter) {
                try {
                    emitter.send(SseEmitter.event()
                        .name(EVENT_NAME)
                        .id(event.requestId() + ":" + event.status() + ":" + event.stage())
                        .data(event));
                } catch (IOException | IllegalStateException exception) {
                    remove(key, emitter);
                }
            }
        }
    }

    private void sendConnected(SseEmitter emitter, Long threadId) {
        try {
            emitter.send(SseEmitter.event()
                .name("connected")
                .reconnectTime(reconnectMillis)
                .data(Map.of("threadId", threadId)));
        } catch (IOException | IllegalStateException exception) {
            emitter.completeWithError(exception);
            throw new IllegalStateException("Failed to initialize SSE connection.", exception);
        }
    }

    private void sendSnapshot(
        SseEmitter emitter,
        Long threadId,
        List<ChartSearchStatusResponse> requests
    ) {
        try {
            emitter.send(SseEmitter.event()
                .name("snapshot")
                .data(new ChartSearchStreamSnapshot(threadId, Instant.now().getEpochSecond(), requests)));
        } catch (IOException | IllegalStateException exception) {
            emitter.completeWithError(exception);
            throw new IllegalStateException("Failed to initialize SSE snapshot.", exception);
        }
    }

    @Scheduled(fixedDelayString = "${app.chart-search.stream.heartbeat-interval-millis:15000}")
    public void heartbeat() {
        emitters.forEach((key, threadEmitters) -> threadEmitters.forEach(emitter -> {
            synchronized (emitter) {
                try {
                    emitter.send(SseEmitter.event().comment("keepalive"));
                } catch (IOException | IllegalStateException exception) {
                    remove(key, emitter);
                }
            }
        }));
    }

    @EventListener(ContextClosedEvent.class)
    public void closeForShutdown() {
        emitters.forEach((key, threadEmitters) -> threadEmitters.forEach(emitter -> {
            synchronized (emitter) {
                try {
                    emitter.send(SseEmitter.event()
                        .name("server-restarting")
                        .reconnectTime(reconnectMillis)
                        .data(Map.of("retryAfterMillis", reconnectMillis)));
                } catch (IOException | IllegalStateException ignored) {
                } finally {
                    remove(key, emitter);
                    emitter.complete();
                }
            }
        }));
        emitters.clear();
    }

    private void remove(StreamKey key, SseEmitter emitter) {
        Timer.Sample sample = streamSamples.remove(emitter);
        if (sample != null) sample.stop(meterRegistry.timer("weasel.search.sse.duration"));
        emitters.computeIfPresent(key, (ignored, threadEmitters) -> {
            threadEmitters.remove(emitter);
            return threadEmitters.isEmpty() ? null : threadEmitters;
        });
    }

    private record StreamKey(Long userId, Long threadId) {
    }
}
