package wcwdfu.weasel.chat.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import wcwdfu.weasel.chat.api.response.ChatMessageListResponse;
import wcwdfu.weasel.chat.api.response.ChatMessageResponse;
import wcwdfu.weasel.chat.api.response.ChatThreadListResponse;
import wcwdfu.weasel.chat.api.response.ChatThreadResponse;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.domain.ChatThreadStatus;
import wcwdfu.weasel.chat.infra.ChatMessageRepository;
import wcwdfu.weasel.chat.infra.ChatThreadRepository;
import wcwdfu.weasel.chat.storage.StoredChatAttachment;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.search.service.ChartSearchCancellationService;
import wcwdfu.weasel.search.service.ChartSearchChatService;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Service
public class ChatService {

    private static final int DEFAULT_THREAD_PAGE_SIZE = 20;
    private static final int MAX_THREAD_PAGE_SIZE = 50;
    private static final int DEFAULT_MESSAGE_PAGE_SIZE = 50;
    private static final int MAX_MESSAGE_PAGE_SIZE = 100;

    private final UserAccountService userAccountService;
    private final ChatThreadRepository threadRepository;
    private final ChatMessageRepository messageRepository;
    private final ChatAttachmentService attachmentService;
    private final ChatContentSupport contentSupport;
    private final ChatLimitPolicy limitPolicy;
    private final ChatResponseMapper responseMapper;
    private final ChartSearchChatService chartSearchChatService;
    private final ChartSearchCancellationService chartSearchCancellationService;

    public ChatService(
        UserAccountService userAccountService,
        ChatThreadRepository threadRepository,
        ChatMessageRepository messageRepository,
        ChatAttachmentService attachmentService,
        ChatContentSupport contentSupport,
        ChatLimitPolicy limitPolicy,
        ChatResponseMapper responseMapper,
        ChartSearchChatService chartSearchChatService,
        ChartSearchCancellationService chartSearchCancellationService
    ) {
        this.userAccountService = userAccountService;
        this.threadRepository = threadRepository;
        this.messageRepository = messageRepository;
        this.attachmentService = attachmentService;
        this.contentSupport = contentSupport;
        this.limitPolicy = limitPolicy;
        this.responseMapper = responseMapper;
        this.chartSearchChatService = chartSearchChatService;
        this.chartSearchCancellationService = chartSearchCancellationService;
    }

    @Transactional(readOnly = true)
    public ChatThreadListResponse threads(
        String googleSub,
        Long beforeLastMessageAt,
        Long beforeThreadId,
        Integer limit
    ) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        int effectiveLimit = limit(limit, DEFAULT_THREAD_PAGE_SIZE, MAX_THREAD_PAGE_SIZE);
        Instant beforeInstant = beforeLastMessageAt == null ? null : Instant.ofEpochSecond(beforeLastMessageAt);

        PageRequest pageRequest = PageRequest.of(0, effectiveLimit + 1);
        List<ChatThread> fetched = beforeInstant == null || beforeThreadId == null
            ? threadRepository.findVisibleThreadsFirstPage(user.getId(), ChatThreadStatus.DELETED, pageRequest)
            : threadRepository.findVisibleThreadsBefore(
                user.getId(),
                ChatThreadStatus.DELETED,
                beforeInstant,
                beforeThreadId,
                pageRequest
            );

        boolean hasMore = fetched.size() > effectiveLimit;
        List<ChatThread> visible = hasMore ? fetched.subList(0, effectiveLimit) : fetched;

        Long nextBeforeLastMessageAt = null;
        Long nextBeforeThreadId = null;
        if (hasMore && !visible.isEmpty()) {
            ChatThread last = visible.get(visible.size() - 1);
            nextBeforeLastMessageAt = last.getLastMessageAt().getEpochSecond();
            nextBeforeThreadId = last.getId();
        }

        return new ChatThreadListResponse(
            visible.stream().map(responseMapper::toThreadResponse).toList(),
            nextBeforeLastMessageAt,
            nextBeforeThreadId
        );
    }

    @Transactional
    public ChatThreadResponse createThread(
        String googleSub,
        String title,
        String content,
        Map<String, Object> contentJson,
        List<MultipartFile> images
    ) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        MessagePayload payload = messagePayload(content, images, "Thread requires an initial message or attachment.");
        limitPolicy.assertCanCreateThread(user.getId());

        List<StoredChatAttachment> storedImages = attachmentService.storeImages(user.getId(), payload.images());
        try {
            ChatThread thread = threadRepository.save(new ChatThread(
                user,
                contentSupport.normalizeTitle(title, payload.content())
            ));
            SavedUserMessage savedMessage = saveUserMessage(thread, user, payload.content(), contentJson, storedImages);

            recordUserAndAssistant(thread, user, savedMessage, payload.content(), contentJson);
            threadRepository.flush();
            return responseMapper.toThreadResponse(thread);
        } catch (RuntimeException exception) {
            attachmentService.deleteStored(storedImages);
            throw exception;
        }
    }

    @Transactional(readOnly = true)
    public ChatThreadResponse thread(String googleSub, Long threadId) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        return responseMapper.toThreadResponse(findThread(user.getId(), threadId));
    }

    @Transactional
    public ChatThreadResponse updateThreadTitle(String googleSub, Long threadId, String title) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        ChatThread thread = findThread(user.getId(), threadId);
        thread.updateTitle(contentSupport.normalizeEditableTitle(title));
        threadRepository.flush();
        return responseMapper.toThreadResponse(thread);
    }

    @Transactional
    public void deleteThread(String googleSub, Long threadId) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        ChatThread thread = findThread(user.getId(), threadId);
        chartSearchCancellationService.cancelActiveForThread(thread.getId());
        attachmentService.deleteStoredForThreadAfterCommit(thread.getId());
        thread.delete();
        threadRepository.flush();
    }

    @Transactional(readOnly = true)
    public StoredChatAttachmentContent attachmentContent(String googleSub, Long attachmentId, String variant) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        return attachmentService.content(user.getId(), attachmentId, variant);
    }

    @Transactional(readOnly = true)
    public ChatMessageListResponse messages(
        String googleSub,
        Long threadId,
        Long beforeMessageId,
        Integer limit
    ) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        ChatThread thread = findThread(user.getId(), threadId);
        int effectiveLimit = limit(limit, DEFAULT_MESSAGE_PAGE_SIZE, MAX_MESSAGE_PAGE_SIZE);

        PageRequest pageRequest = PageRequest.of(0, effectiveLimit + 1);
        List<ChatMessage> fetched = beforeMessageId == null
            ? messageRepository.findMessageFirstPage(thread.getId(), pageRequest)
            : messageRepository.findMessagePageBefore(thread.getId(), beforeMessageId, pageRequest);

        boolean hasMore = fetched.size() > effectiveLimit;
        List<ChatMessage> pageDesc = hasMore ? fetched.subList(0, effectiveLimit) : fetched;
        Long nextBeforeMessageId = hasMore && !pageDesc.isEmpty()
            ? pageDesc.get(pageDesc.size() - 1).getId()
            : null;

        List<ChatMessage> pageAsc = new ArrayList<>(pageDesc);
        pageAsc.sort(Comparator.comparing(ChatMessage::getId));
        Map<Long, List<ChatAttachment>> attachments = attachmentService.attachmentsByMessageId(
            pageAsc.stream().map(ChatMessage::getId).toList()
        );
        long previousUserTurnCount = pageAsc.isEmpty()
            ? 0
            : messageRepository.countByThreadIdAndRoleAndIdLessThan(
                thread.getId(),
                ChatMessageRole.USER,
                pageAsc.get(0).getId()
            );

        return new ChatMessageListResponse(
            thread.getId(),
            messageResponses(pageAsc, attachments, previousUserTurnCount),
            nextBeforeMessageId
        );
    }

    @Transactional
    public ChatMessageResponse createUserMessage(
        String googleSub,
        Long threadId,
        String content,
        Map<String, Object> contentJson,
        List<MultipartFile> images
    ) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        ChatThread thread = findThread(user.getId(), threadId);

        MessagePayload payload = messagePayload(content, images, "Message requires content or attachment.");
        limitPolicy.assertCanAppendProcess(thread.getId());

        List<StoredChatAttachment> storedImages = attachmentService.storeImages(user.getId(), payload.images());
        try {
            SavedUserMessage savedMessage = saveUserMessage(
                thread,
                user,
                payload.content(),
                contentJson,
                storedImages
            );

            recordUserAndAssistant(thread, user, savedMessage, payload.content(), contentJson);
            threadRepository.flush();
            return responseMapper.toMessageResponse(
                savedMessage.message(),
                savedMessage.attachments(),
                userTurnIndex(savedMessage.message())
            );
        } catch (RuntimeException exception) {
            attachmentService.deleteStored(storedImages);
            throw exception;
        }
    }

    private List<ChatMessageResponse> messageResponses(
        List<ChatMessage> messages,
        Map<Long, List<ChatAttachment>> attachments,
        long previousUserTurnCount
    ) {
        List<ChatMessageResponse> responses = new ArrayList<>(messages.size());
        long userTurnIndex = previousUserTurnCount;
        for (ChatMessage message : messages) {
            Integer responseUserTurnIndex = null;
            if (message.getRole() == ChatMessageRole.USER) {
                userTurnIndex++;
                responseUserTurnIndex = Math.toIntExact(userTurnIndex);
            }
            responses.add(responseMapper.toMessageResponse(
                message,
                attachments.getOrDefault(message.getId(), List.of()),
                responseUserTurnIndex
            ));
        }
        return responses;
    }

    private Integer userTurnIndex(ChatMessage message) {
        if (message.getRole() != ChatMessageRole.USER) {
            return null;
        }
        long index = messageRepository.countByThreadIdAndRoleAndIdLessThanEqual(
            message.getThread().getId(),
            ChatMessageRole.USER,
            message.getId()
        );
        return Math.toIntExact(index);
    }

    private MessagePayload messagePayload(String content, List<MultipartFile> images, String emptyPayloadMessage) {
        String normalizedContent = contentSupport.normalizeContent(content);
        List<MultipartFile> imageFiles = contentSupport.images(images);
        assertMessagePayloadPresent(normalizedContent, imageFiles, emptyPayloadMessage);
        return new MessagePayload(normalizedContent, imageFiles);
    }

    private SavedUserMessage saveUserMessage(
        ChatThread thread,
        UserAccount user,
        String content,
        Map<String, Object> contentJson,
        List<StoredChatAttachment> storedAttachments
    ) {
        ChatMessage message = messageRepository.save(new ChatMessage(
            thread,
            user,
            ChatMessageRole.USER,
            content,
            contentJson
        ));
        List<ChatAttachment> attachments = attachmentService.saveAttachments(message, storedAttachments);
        messageRepository.flush();
        return new SavedUserMessage(message, attachments, storedAttachments);
    }

    private void recordUserAndAssistant(
        ChatThread thread,
        UserAccount user,
        SavedUserMessage savedMessage,
        String content,
        Map<String, Object> contentJson
    ) {
        thread.recordMessage(
            contentSupport.preview(content, savedMessage.storedAttachments()),
            contentSupport.messageCreatedAt(savedMessage.message())
        );
        ChatMessage assistantMessage = chartSearchChatService.createAssistantMessageIfSearch(
            user,
            thread,
            savedMessage.message(),
            content,
            contentJson,
            savedMessage.attachments(),
            savedMessage.storedAttachments()
        );
        if (assistantMessage != null) {
            thread.recordMessage(assistantMessage.getContent(), contentSupport.messageCreatedAt(assistantMessage));
        }
    }

    private ChatThread findThread(Long userId, Long threadId) {
        if (threadId == null) {
            throw invalidRequest("threadId is required.", Map.of("parameter", "threadId"));
        }
        return threadRepository.findByIdAndUserAccountIdAndStatusNot(threadId, userId, ChatThreadStatus.DELETED)
            .orElseThrow(() -> new ChatApiException(
                HttpStatus.NOT_FOUND,
                "CHAT_THREAD_NOT_FOUND",
                "Chat thread was not found.",
                Map.of("threadId", threadId)
            ));
    }

    private void assertMessagePayloadPresent(
        String content,
        List<MultipartFile> images,
        String message
    ) {
        if (content.isBlank() && images.isEmpty()) {
            throw invalidRequest(message, Map.of("parameter", "content"));
        }
    }

    private int limit(Integer value, int defaultValue, int maxValue) {
        if (value == null) {
            return defaultValue;
        }
        if (value < 1) {
            throw invalidRequest("limit must be greater than zero.", Map.of("limit", value));
        }
        return Math.min(value, maxValue);
    }

    private ChatApiException invalidRequest(String message, Map<String, Object> details) {
        return new ChatApiException(HttpStatus.BAD_REQUEST, "CHAT_INVALID_REQUEST", message, details);
    }

    private record SavedUserMessage(
        ChatMessage message,
        List<ChatAttachment> attachments,
        List<StoredChatAttachment> storedAttachments
    ) {
    }

    private record MessagePayload(
        String content,
        List<MultipartFile> images
    ) {
    }
}
