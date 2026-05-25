package wcwdfu.weasel.search.service;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import wcwdfu.weasel.chat.domain.ChatThreadStatus;
import wcwdfu.weasel.chat.infra.ChatThreadRepository;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.api.response.ChartSearchStreamEvent;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Service
public class ChartSearchStreamService {

    private static final long TIMEOUT_MILLIS = 30L * 60L * 1000L;
    private static final String EVENT_NAME = "chart-search";

    private final UserAccountService userAccountService;
    private final ChatThreadRepository threadRepository;
    private final Map<StreamKey, CopyOnWriteArrayList<SseEmitter>> emitters = new ConcurrentHashMap<>();

    public ChartSearchStreamService(
        UserAccountService userAccountService,
        ChatThreadRepository threadRepository
    ) {
        this.userAccountService = userAccountService;
        this.threadRepository = threadRepository;
    }

    @Transactional(readOnly = true)
    public SseEmitter subscribe(String googleSub, Long threadId) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        threadRepository.findByIdAndUserAccountIdAndStatusNot(threadId, user.getId(), ChatThreadStatus.DELETED)
            .orElseThrow(() -> new ChatApiException(
                HttpStatus.NOT_FOUND,
                "CHAT_THREAD_NOT_FOUND",
                "Chat thread was not found.",
                Map.of("threadId", threadId)
            ));

        SseEmitter emitter = new SseEmitter(TIMEOUT_MILLIS);
        StreamKey key = new StreamKey(user.getId(), threadId);
        emitters.computeIfAbsent(key, ignored -> new CopyOnWriteArrayList<>()).add(emitter);
        emitter.onCompletion(() -> remove(key, emitter));
        emitter.onTimeout(() -> remove(key, emitter));
        emitter.onError(ignored -> remove(key, emitter));
        sendConnected(emitter, threadId);
        return emitter;
    }

    public void publish(Long userId, Long threadId, ChartSearchStreamEvent event) {
        StreamKey key = new StreamKey(userId, threadId);
        List<SseEmitter> threadEmitters = emitters.get(key);
        if (threadEmitters == null || threadEmitters.isEmpty()) {
            return;
        }
        for (SseEmitter emitter : threadEmitters) {
            try {
                emitter.send(SseEmitter.event()
                    .name(EVENT_NAME)
                    .id(event.requestId() + ":" + event.status())
                    .data(event));
            } catch (IOException | IllegalStateException exception) {
                remove(key, emitter);
            }
        }
    }

    private void sendConnected(SseEmitter emitter, Long threadId) {
        try {
            emitter.send(SseEmitter.event()
                .name("connected")
                .data(Map.of("threadId", threadId)));
        } catch (IOException | IllegalStateException exception) {
            emitter.completeWithError(exception);
        }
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
