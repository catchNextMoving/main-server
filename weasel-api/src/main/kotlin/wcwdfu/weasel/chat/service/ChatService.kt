package wcwdfu.weasel.chat.service

import wcwdfu.weasel.common.text.isJavaBlank

import kotlin.math.min
import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatMessageRole
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.chat.domain.ChatThreadStatus

import org.springframework.data.domain.PageRequest
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.multipart.MultipartFile
import wcwdfu.weasel.chat.api.response.ChatMessageListResponse
import wcwdfu.weasel.chat.api.response.ChatMessageResponse
import wcwdfu.weasel.chat.api.response.ChatThreadListResponse
import wcwdfu.weasel.chat.api.response.ChatThreadResponse
import wcwdfu.weasel.chat.infra.ChatMessageRepository
import wcwdfu.weasel.chat.infra.ChatThreadRepository
import wcwdfu.weasel.chat.storage.StoredChatAttachment
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent
import wcwdfu.weasel.search.service.ChartSearchCancellationService
import wcwdfu.weasel.search.service.ChartSearchChatService
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Instant

@Service
class ChatService(
    private val userAccountService: UserAccountService,
    private val threadRepository: ChatThreadRepository,
    private val messageRepository: ChatMessageRepository,
    private val attachmentService: ChatAttachmentService,
    private val contentSupport: ChatContentSupport,
    private val limitPolicy: ChatLimitPolicy,
    private val responseMapper: ChatResponseMapper,
    private val chartSearchChatService: ChartSearchChatService,
    private val chartSearchCancellationService: ChartSearchCancellationService
) {
    @Transactional(readOnly = true)
    fun threads(
        googleSub: String?,
        beforeLastMessageAt: Long?,
        beforeThreadId: Long?,
        limit: Int?
    ): ChatThreadListResponse {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        val effectiveLimit = limit(limit, DEFAULT_THREAD_PAGE_SIZE, MAX_THREAD_PAGE_SIZE)
        val beforeInstant = if (beforeLastMessageAt == null) null else Instant.ofEpochSecond(beforeLastMessageAt)

        val pageRequest = PageRequest.of(0, effectiveLimit + 1)
        val fetched = if (beforeInstant == null || beforeThreadId == null)
            threadRepository.findVisibleThreadsFirstPage(user.id, ChatThreadStatus.DELETED, pageRequest)
        else
            threadRepository.findVisibleThreadsBefore(
                user.id,
                ChatThreadStatus.DELETED,
                beforeInstant,
                beforeThreadId,
                pageRequest
            )

        val hasMore = fetched.size > effectiveLimit
        val visible: MutableList<ChatThread> = if (hasMore) fetched.subList(0, effectiveLimit) else fetched

        var nextBeforeLastMessageAt: Long? = null
        var nextBeforeThreadId: Long? = null
        if (hasMore && !visible.isEmpty()) {
            val last = visible.get(visible.size - 1)
            nextBeforeLastMessageAt = last.lastMessageAt!!.getEpochSecond()
            nextBeforeThreadId = last.id
        }

        return ChatThreadListResponse(
            visible.stream().map<ChatThreadResponse> { thread: ChatThread -> responseMapper.toThreadResponse(thread) }
                .toList(),
            nextBeforeLastMessageAt,
            nextBeforeThreadId
        )
    }

    @Transactional
    fun createThread(
        googleSub: String?,
        title: String?,
        content: String?,
        contentJson: MutableMap<String, Any?>?,
        images: MutableList<MultipartFile>?
    ): ChatThreadResponse? {
        val user = userAccountService.getByGoogleSubForUpdateOrThrow(googleSub)
        val payload = messagePayload(content, images, "Thread requires an initial message or attachment.")
        limitPolicy.assertCanCreateThread(user.id)

        val storedImages = attachmentService.storeImages(user.id, payload.images!!)
        try {
            val thread: ChatThread = threadRepository.save<ChatThread>(
                wcwdfu.weasel.chat.domain.ChatThread(
                    user,
                    contentSupport.normalizeTitle(title, payload.content!!)
                )
            )
            val savedMessage = saveUserMessage(thread, user, payload.content, contentJson, storedImages)

            recordUserAndAssistant(thread, user, savedMessage, payload.content, contentJson)
            threadRepository.flush()
            return responseMapper.toThreadResponse(thread)
        } catch (exception: RuntimeException) {
            attachmentService.deleteStored(storedImages)
            throw exception
        }
    }

    @Transactional(readOnly = true)
    fun thread(googleSub: String?, threadId: Long): ChatThreadResponse? {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        return responseMapper.toThreadResponse(findThread(user.id, threadId))
    }

    @Transactional
    fun updateThreadTitle(googleSub: String?, threadId: Long, title: String?): ChatThreadResponse? {
        val user = userAccountService.getByGoogleSubForUpdateOrThrow(googleSub)
        val thread = findThreadForUpdate(user.id, threadId)
        thread.updateTitle(contentSupport.normalizeEditableTitle(title))
        threadRepository.flush()
        return responseMapper.toThreadResponse(thread)
    }

    @Transactional
    fun deleteThread(googleSub: String?, threadId: Long) {
        val user = userAccountService.getByGoogleSubForUpdateOrThrow(googleSub)
        val thread = findThread(user.id, threadId)
        chartSearchCancellationService.cancelActiveForThread(thread.id)
        attachmentService.deleteStoredForThreadAfterCommit(thread.id)
        // Search workers lock the request before the thread; keep the same order here.
        threadRepository.markDeleted(threadId, ChatThreadStatus.DELETED, Instant.now())
    }

    @Transactional(readOnly = true)
    fun attachmentContent(googleSub: String?, attachmentId: Long?, variant: String?): StoredChatAttachmentContent? {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        return attachmentService.content(user.id, attachmentId!!, variant)
    }

    @Transactional(readOnly = true)
    fun messages(
        googleSub: String?,
        threadId: Long,
        beforeMessageId: Long?,
        limit: Int?
    ): ChatMessageListResponse {
        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        val thread = findThread(user.id, threadId)
        val effectiveLimit = limit(limit, DEFAULT_MESSAGE_PAGE_SIZE, MAX_MESSAGE_PAGE_SIZE)

        val pageRequest = PageRequest.of(0, effectiveLimit + 1)
        val fetched = if (beforeMessageId == null)
            messageRepository.findMessageFirstPage(thread.id, pageRequest)
        else
            messageRepository.findMessagePageBefore(thread.id, beforeMessageId, pageRequest)

        val hasMore = fetched.size > effectiveLimit
        val pageDesc = if (hasMore) fetched.subList(0, effectiveLimit) else fetched
        val nextBeforeMessageId = if (hasMore && !pageDesc.isEmpty())
            pageDesc.get(pageDesc.size - 1).id
        else
            null

        val pageAsc: MutableList<ChatMessage> = ArrayList<ChatMessage>(pageDesc)
        pageAsc.sortWith(compareBy { it.id })
        val attachments = attachmentService.attachmentsByMessageId(
            pageAsc.stream().map<Long> { obj: ChatMessage -> obj.id }.toList()
        )
        val previousUserTurnCount = if (pageAsc.isEmpty())
            0
        else
            messageRepository.countByThreadIdAndRoleAndIdLessThan(
                thread.id,
                ChatMessageRole.USER,
                pageAsc.get(0).id
            )

        return ChatMessageListResponse(
            thread.id,
            messageResponses(pageAsc, attachments, previousUserTurnCount),
            nextBeforeMessageId
        )
    }

    @Transactional
    fun createUserMessage(
        googleSub: String?,
        threadId: Long,
        content: String?,
        contentJson: MutableMap<String, Any?>?,
        images: MutableList<MultipartFile>?
    ): ChatMessageResponse? {
        val user = userAccountService.getByGoogleSubForUpdateOrThrow(googleSub)
        val thread = findThreadForUpdate(user.id, threadId)

        val payload = messagePayload(content, images, "Message requires content or attachment.")
        limitPolicy.assertCanAppendProcess(thread.id)

        val storedImages = attachmentService.storeImages(user.id, payload.images!!)
        try {
            val savedMessage = saveUserMessage(
                thread,
                user,
                payload.content,
                contentJson,
                storedImages
            )

            recordUserAndAssistant(thread, user, savedMessage, payload.content!!, contentJson)
            threadRepository.flush()
            return responseMapper.toMessageResponse(
                savedMessage.message!!,
                savedMessage.attachments!!,
                userTurnIndex(savedMessage.message)
            )
        } catch (exception: RuntimeException) {
            attachmentService.deleteStored(storedImages)
            throw exception
        }
    }

    private fun messageResponses(
        messages: MutableList<ChatMessage>,
        attachments: MutableMap<Long, MutableList<ChatAttachment>>,
        previousUserTurnCount: Long
    ): MutableList<ChatMessageResponse> {
        val responses: MutableList<ChatMessageResponse> = ArrayList<ChatMessageResponse>(messages.size)
        var userTurnIndex = previousUserTurnCount
        for (message in messages) {
            var responseUserTurnIndex: Int? = null
            if (message.role == ChatMessageRole.USER) {
                userTurnIndex++
                responseUserTurnIndex = Math.toIntExact(userTurnIndex)
            }
            responses.add(
                responseMapper.toMessageResponse(
                    message,
                    attachments.getOrDefault(message.id, mutableListOf<ChatAttachment>()),
                    responseUserTurnIndex
                )
            )
        }
        return responses
    }

    private fun userTurnIndex(message: ChatMessage): Int? {
        if (message.role != ChatMessageRole.USER) return null
        val index = messageRepository.countByThreadIdAndRoleAndIdLessThanEqual(
            message.thread!!.id,
            ChatMessageRole.USER,
            message.id
        )
        return Math.toIntExact(index)
    }

    private fun messagePayload(
        content: String?,
        images: MutableList<MultipartFile>?,
        emptyPayloadMessage: String?
    ): MessagePayload {
        val normalizedContent = contentSupport.normalizeContent(content)
        val imageFiles = contentSupport.images(images)
        assertMessagePayloadPresent(normalizedContent, imageFiles, emptyPayloadMessage)
        return MessagePayload(normalizedContent, imageFiles)
    }

    private fun saveUserMessage(
        thread: ChatThread?,
        user: UserAccount?,
        content: String?,
        contentJson: MutableMap<String, Any?>?,
        storedAttachments: MutableList<StoredChatAttachment>
    ): SavedUserMessage {
        val message: ChatMessage = messageRepository.save<ChatMessage>(
            wcwdfu.weasel.chat.domain.ChatMessage(
                thread,
                user,
                wcwdfu.weasel.chat.domain.ChatMessageRole.USER,
                content,
                contentJson
            )
        )
        val attachments = attachmentService.saveAttachments(message, storedAttachments)
        messageRepository.flush()
        return SavedUserMessage(message, attachments, storedAttachments)
    }

    private fun recordUserAndAssistant(
        thread: ChatThread,
        user: UserAccount?,
        savedMessage: SavedUserMessage,
        content: String,
        contentJson: MutableMap<String, Any?>?
    ) {
        thread.recordMessage(
            contentSupport.preview(content, savedMessage.storedAttachments!!),
            contentSupport.messageCreatedAt(savedMessage.message!!)
        )
        val assistantMessage = chartSearchChatService.createAssistantMessageIfSearch(
            user!!,
            thread,
            savedMessage.message,
            content,
            contentJson,
            savedMessage.attachments,
            savedMessage.storedAttachments
        )
        if (assistantMessage != null) {
            thread.recordMessage(assistantMessage.content, contentSupport.messageCreatedAt(assistantMessage))
        }
    }

    private fun findThreadForUpdate(userId: Long?, threadId: Long): ChatThread {
        return threadRepository.findOwnedForUpdate(threadId, userId, ChatThreadStatus.DELETED)
            .orElseThrow { threadNotFound(threadId) }
    }

    private fun threadNotFound(threadId: Long): ChatApiException {
        return ChatApiException(
            HttpStatus.NOT_FOUND, "CHAT_THREAD_NOT_FOUND", "Chat thread was not found.",
            java.util.Map.of<String, Any?>("threadId", threadId)
        )
    }

    private fun findThread(userId: Long?, threadId: Long): ChatThread {
        return threadRepository.findByIdAndUserAccountIdAndStatusNot(threadId, userId, ChatThreadStatus.DELETED)
            .orElseThrow { threadNotFound(threadId) }
    }

    private fun assertMessagePayloadPresent(
        content: String,
        images: MutableList<MultipartFile>,
        message: String?
    ) {
        if (content.isJavaBlank() && images.isEmpty()) {
            throw invalidRequest(message, java.util.Map.of<String, Any?>("parameter", "content"))
        }
    }

    private fun limit(value: Int?, defaultValue: Int, maxValue: Int): Int {
        if (value == null) return defaultValue
        if (value < 1) {
            throw invalidRequest("limit must be greater than zero.", java.util.Map.of<String, Any?>("limit", value))
        }
        return min(value, maxValue)
    }

    private fun invalidRequest(message: String?, details: MutableMap<String, Any?>?): ChatApiException {
        return ChatApiException(HttpStatus.BAD_REQUEST, "CHAT_INVALID_REQUEST", message, details)
    }

    @kotlin.jvm.JvmRecord
    private data class SavedUserMessage(
        val message: ChatMessage?,
        val attachments: MutableList<ChatAttachment>?,
        val storedAttachments: MutableList<StoredChatAttachment>?
    )

    @kotlin.jvm.JvmRecord
    private data class MessagePayload(
        val content: String?,
        val images: MutableList<MultipartFile>?
    )

    companion object {
        private const val DEFAULT_THREAD_PAGE_SIZE = 20
        private const val MAX_THREAD_PAGE_SIZE = 50
        private const val DEFAULT_MESSAGE_PAGE_SIZE = 50
        private const val MAX_MESSAGE_PAGE_SIZE = 100
    }
}
