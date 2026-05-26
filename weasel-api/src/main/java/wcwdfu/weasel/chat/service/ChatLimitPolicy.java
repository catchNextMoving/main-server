package wcwdfu.weasel.chat.service;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThreadStatus;
import wcwdfu.weasel.chat.infra.ChatMessageRepository;
import wcwdfu.weasel.chat.infra.ChatThreadRepository;

@Component
public class ChatLimitPolicy {

    private static final int MAX_THREADS_PER_USER = 40;
    private static final int MAX_PROCESSES_PER_THREAD = 40;

    private final ChatThreadRepository threadRepository;
    private final ChatMessageRepository messageRepository;

    public ChatLimitPolicy(
        ChatThreadRepository threadRepository,
        ChatMessageRepository messageRepository
    ) {
        this.threadRepository = threadRepository;
        this.messageRepository = messageRepository;
    }

    public void assertCanCreateThread(Long userId) {
        long visibleThreadCount = threadRepository.countByUserAccountIdAndStatusNot(
            userId,
            ChatThreadStatus.DELETED
        );
        if (visibleThreadCount >= MAX_THREADS_PER_USER) {
            throw new ChatApiException(
                HttpStatus.CONFLICT,
                "CHAT_THREAD_LIMIT_EXCEEDED",
                "Chat thread limit exceeded.",
                Map.of("maxThreads", MAX_THREADS_PER_USER)
            );
        }
    }

    public void assertCanAppendProcess(Long threadId) {
        long processCount = messageRepository.countByThreadIdAndRole(threadId, ChatMessageRole.USER);
        if (processCount >= MAX_PROCESSES_PER_THREAD) {
            throw new ChatApiException(
                HttpStatus.CONFLICT,
                "CHAT_THREAD_PROCESS_LIMIT_EXCEEDED",
                "Chat thread process limit exceeded.",
                Map.of("maxProcessesPerThread", MAX_PROCESSES_PER_THREAD)
            );
        }
    }
}
