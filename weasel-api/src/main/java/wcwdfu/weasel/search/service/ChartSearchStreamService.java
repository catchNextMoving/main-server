package wcwdfu.weasel.search.service;

import java.io.IOException;
import java.time.Instant;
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
    private final Map<StreamKey, CopyOnWriteArrayList<SseEmitter>> emitters = new ConcurrentHashMap<>();

    public ChartSearchStreamService(
        ChartSearchQueryService queryService,
        ChartSearchRedisEventPublisher eventPublisher,
        @Value("${app.chart-search.stream.timeout-millis:1800000}") long timeoutMillis,
        @Value("${app.chart-search.stream.reconnect-millis:3000}") long reconnectMillis
    ) {
        if (timeoutMillis <= 0) throw new IllegalArgumentException("SSE timeout must be positive.");
        if (reconnectMillis <= 0) throw new IllegalArgumentException("SSE reconnect delay must be positive.");
        this.queryService = queryService;
        this.eventPublisher = eventPublisher;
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
            emitters.computeIfAbsent(key, ignored -> new CopyOnWriteArrayList<>()).add(emitter);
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
                    emitter.complete();
                }
            }
        }));
        emitters.clear();
    }

    private void remove(StreamKey key, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> threadEmitters = emitters.get(key);
        if (threadEmitters == null) {
            return;
        }
        threadEmitters.remove(emitter);
        if (threadEmitters.isEmpty()) {
            emitters.remove(key, threadEmitters);
        }
    }

    private record StreamKey(Long userId, Long threadId) {
    }
}
