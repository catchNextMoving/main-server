package wcwdfu.weasel.chat.service

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import wcwdfu.weasel.chat.domain.ChatMessageRole
import wcwdfu.weasel.chat.domain.ChatThreadStatus
import wcwdfu.weasel.chat.infra.ChatMessageRepository
import wcwdfu.weasel.chat.infra.ChatThreadRepository

@Component
class ChatLimitPolicy(
    private val threadRepository: ChatThreadRepository,
    private val messageRepository: ChatMessageRepository
) {
    fun assertCanCreateThread(userId: Long?) {
        val visibleThreadCount = threadRepository.countByUserAccountIdAndStatusNot(
            userId,
            ChatThreadStatus.DELETED
        )
        if (visibleThreadCount >= MAX_THREADS_PER_USER) {
            throw ChatApiException(
                HttpStatus.CONFLICT,
                "CHAT_THREAD_LIMIT_EXCEEDED",
                "Chat thread limit exceeded.",
                java.util.Map.of<String, Any?>("maxThreads", MAX_THREADS_PER_USER)
            )
        }
    }

    fun assertCanAppendProcess(threadId: Long?) {
        val processCount = messageRepository.countByThreadIdAndRole(threadId, ChatMessageRole.USER)
        if (processCount >= MAX_PROCESSES_PER_THREAD) {
            throw ChatApiException(
                HttpStatus.CONFLICT,
                "CHAT_THREAD_PROCESS_LIMIT_EXCEEDED",
                "Chat thread process limit exceeded.",
                java.util.Map.of<String, Any?>("maxProcessesPerThread", MAX_PROCESSES_PER_THREAD)
            )
        }
    }

    companion object {
        private const val MAX_THREADS_PER_USER = 40
        private const val MAX_PROCESSES_PER_THREAD = 40
    }
}
