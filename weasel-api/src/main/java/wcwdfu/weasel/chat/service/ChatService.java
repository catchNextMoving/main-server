package wcwdfu.weasel.chat.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import wcwdfu.weasel.chat.api.response.ChatAttachmentResponse;
import wcwdfu.weasel.chat.api.response.ChatMessageListResponse;
import wcwdfu.weasel.chat.api.response.ChatMessageResponse;
import wcwdfu.weasel.chat.api.response.ChatThreadListResponse;
import wcwdfu.weasel.chat.api.response.ChatThreadResponse;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.domain.ChatThreadStatus;
import wcwdfu.weasel.chat.infra.ChatAttachmentRepository;
import wcwdfu.weasel.chat.infra.ChatMessageRepository;
import wcwdfu.weasel.chat.infra.ChatThreadRepository;
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage;
import wcwdfu.weasel.chat.storage.StoredChatAttachment;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.search.service.ChartSearchChatService;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Service
public class ChatService {

    private static final int DEFAULT_THREAD_LIMIT = 20;
    private static final int MAX_THREAD_LIMIT = 50;
    private static final int DEFAULT_MESSAGE_LIMIT = 50;
    private static final int MAX_MESSAGE_LIMIT = 100;
    private static final int MAX_TITLE_LENGTH = 120;
    private static final int MAX_PREVIEW_LENGTH = 200;
    private static final int MAX_CONTENT_LENGTH = 20_000;

    private final UserAccountService userAccountService;
    private final ChatThreadRepository threadRepository;
    private final ChatMessageRepository messageRepository;
    private final ChatAttachmentRepository attachmentRepository;
    private final ChatAttachmentStorage attachmentStorage;
    private final ChartSearchChatService chartSearchChatService;
    private final ObjectMapper objectMapper;

    public ChatService(
        UserAccountService userAccountService,
        ChatThreadRepository threadRepository,
        ChatMessageRepository messageRepository,
        ChatAttachmentRepository attachmentRepository,
        ChatAttachmentStorage attachmentStorage,
        ChartSearchChatService chartSearchChatService,
        ObjectMapper objectMapper
    ) {
        this.userAccountService = userAccountService;
        this.threadRepository = threadRepository;
        this.messageRepository = messageRepository;
        this.attachmentRepository = attachmentRepository;
        this.attachmentStorage = attachmentStorage;
        this.chartSearchChatService = chartSearchChatService;
        this.objectMapper = objectMapper;
    }

    @Transactional(readOnly = true)
    public ChatThreadListResponse threads(
        String googleSub,
        Long beforeLastMessageAt,
        Long beforeThreadId,
        Integer limit
    ) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        int effectiveLimit = limit(limit, DEFAULT_THREAD_LIMIT, MAX_THREAD_LIMIT);
        Instant beforeInstant = beforeLastMessageAt == null ? null : Instant.ofEpochSecond(beforeLastMessageAt);

        PageRequest pageRequest = PageRequest.of(0, effectiveLimit + 1);
        List<ChatThread> fetched = beforeInstant == null || beforeThreadId == null
            ? threadRepository.findVisibleThreadsFirstPage(
                user.getId(),
                ChatThreadStatus.DELETED,
                pageRequest
            )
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
            visible.stream()
                .map(this::toThreadResponse)
                .toList(),
            nextBeforeLastMessageAt,
            nextBeforeThreadId
        );
    }

    @Transactional
    public ChatThreadResponse createThread(
        String googleSub,
        String title,
        String content,
        String contentJson,
        List<MultipartFile> images
    ) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        String initialMessage = normalizeContent(content);
        List<MultipartFile> imageFiles = images(images);

        if (initialMessage.isBlank() && imageFiles.isEmpty()) {
            throw invalidRequest(
                "Thread requires an initial message or attachment.",
                Map.of("parameter", "content")
            );
        }

        List<StoredChatAttachment> storedImages = storeImages(user.getId(), imageFiles);
        try {
            String normalizedTitle = normalizeTitle(title, initialMessage);
            ChatThread thread = threadRepository.save(new ChatThread(user, normalizedTitle));
            Map<String, Object> parsedContentJson = parseJson(contentJson, "contentJson");
            ChatMessage message = saveMessage(
                thread,
                user,
                ChatMessageRole.USER,
                initialMessage,
                parsedContentJson,
                storedImages
            );
            thread.recordMessage(preview(initialMessage, storedImages), messageCreatedAt(message));
            List<ChatAttachment> attachments = attachmentRepository.findByMessageIdInOrderByIdAsc(
                List.of(message.getId())
            );
            ChatMessage assistantMessage = chartSearchChatService.createAssistantMessageIfSearch(
                user,
                thread,
                message,
                initialMessage,
                parsedContentJson,
                attachments
            );
            if (assistantMessage != null) {
                thread.recordMessage(assistantMessage.getContent(), messageCreatedAt(assistantMessage));
            }
            threadRepository.flush();

            return toThreadResponse(thread);
        } catch (RuntimeException exception) {
            deleteStored(storedImages);
            throw exception;
        }
    }

    @Transactional(readOnly = true)
    public ChatThreadResponse thread(String googleSub, Long threadId) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        return toThreadResponse(findThread(user.getId(), threadId));
    }

    @Transactional
    public void deleteThread(String googleSub, Long threadId) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        ChatThread thread = findThread(user.getId(), threadId);
        thread.delete();
        threadRepository.flush();
    }

    @Transactional(readOnly = true)
    public StoredChatAttachmentContent attachmentContent(String googleSub, Long attachmentId) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        ChatAttachment attachment = attachmentRepository.findByIdAndMessageThreadUserAccountId(
                attachmentId,
                user.getId()
            )
            .orElseThrow(() -> new ChatApiException(
                HttpStatus.NOT_FOUND,
                "CHAT_ATTACHMENT_NOT_FOUND",
                "Chat attachment was not found.",
                Map.of("attachmentId", attachmentId)
            ));
        return attachmentStorage.load(
            attachment.getStorageProvider(),
            attachment.getStorageKey(),
            attachment.getMimeType(),
            attachment.getFileSizeBytes()
        );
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
        int effectiveLimit = limit(limit, DEFAULT_MESSAGE_LIMIT, MAX_MESSAGE_LIMIT);

        PageRequest pageRequest = PageRequest.of(0, effectiveLimit + 1);
        List<ChatMessage> fetched = beforeMessageId == null
            ? messageRepository.findMessageFirstPage(thread.getId(), pageRequest)
            : messageRepository.findMessagePageBefore(thread.getId(), beforeMessageId, pageRequest);
        boolean hasMore = fetched.size() > effectiveLimit;
        List<ChatMessage> pageDesc = hasMore ? fetched.subList(0, effectiveLimit) : fetched;
        Long nextBeforeMessageId = null;
        if (hasMore && !pageDesc.isEmpty()) {
            nextBeforeMessageId = pageDesc.get(pageDesc.size() - 1).getId();
        }

        List<ChatMessage> pageAsc = new ArrayList<>(pageDesc);
        pageAsc.sort(Comparator.comparing(ChatMessage::getId));
        Map<Long, List<ChatAttachment>> attachments = attachmentsByMessageId(pageAsc);

        return new ChatMessageListResponse(
            thread.getId(),
            pageAsc.stream()
                .map(message -> toMessageResponse(message, attachments.getOrDefault(message.getId(), List.of())))
                .toList(),
            nextBeforeMessageId
        );
    }

    @Transactional
    public ChatMessageResponse createUserMessage(
        String googleSub,
        Long threadId,
        String content,
        String contentJson,
        List<MultipartFile> images
    ) {
        UserAccount user = userAccountService.getByGoogleSubOrThrow(googleSub);
        ChatThread thread = findThread(user.getId(), threadId);

        String normalizedContent = normalizeContent(content);
        List<MultipartFile> imageFiles = images(images);
        if (normalizedContent.isBlank() && imageFiles.isEmpty()) {
            throw invalidRequest("Message requires content or attachment.", Map.of("parameter", "content"));
        }

        List<StoredChatAttachment> storedImages = storeImages(user.getId(), imageFiles);
        try {
            Map<String, Object> parsedContentJson = parseJson(contentJson, "contentJson");
            ChatMessage message = saveMessage(
                thread,
                user,
                ChatMessageRole.USER,
                normalizedContent,
                parsedContentJson,
                storedImages
            );
            thread.recordMessage(preview(normalizedContent, storedImages), messageCreatedAt(message));
            List<ChatAttachment> attachments = attachmentRepository.findByMessageIdInOrderByIdAsc(
                List.of(message.getId())
            );
            ChatMessage assistantMessage = chartSearchChatService.createAssistantMessageIfSearch(
                user,
                thread,
                message,
                normalizedContent,
                parsedContentJson,
                attachments
            );
            if (assistantMessage != null) {
                thread.recordMessage(assistantMessage.getContent(), messageCreatedAt(assistantMessage));
            }
            threadRepository.flush();
            return toMessageResponse(message, attachments);
        } catch (RuntimeException exception) {
            deleteStored(storedImages);
            throw exception;
        }
    }

    private ChatMessage saveMessage(
        ChatThread thread,
        UserAccount user,
        ChatMessageRole role,
        String content,
        Map<String, Object> contentJson,
        List<StoredChatAttachment> storedAttachments
    ) {
        ChatMessage message = messageRepository.save(new ChatMessage(thread, user, role, content, contentJson));
        List<ChatAttachment> attachments = storedAttachments.stream()
            .map(stored -> toAttachment(message, stored))
            .toList();
        if (!attachments.isEmpty()) {
            attachmentRepository.saveAll(attachments);
        }
        messageRepository.flush();
        attachmentRepository.flush();
        return message;
    }

    private ChatThread findThread(Long userId, Long threadId) {
        if (threadId == null) {
            throw invalidRequest("threadId is required.", Map.of("parameter", "threadId"));
        }
        return threadRepository.findByIdAndUserAccountIdAndStatusNot(
                threadId,
                userId,
                ChatThreadStatus.DELETED
            )
            .orElseThrow(() -> new ChatApiException(
                HttpStatus.NOT_FOUND,
                "CHAT_THREAD_NOT_FOUND",
                "Chat thread was not found.",
                Map.of("threadId", threadId)
            ));
    }

    private ChatAttachment toAttachment(ChatMessage message, StoredChatAttachment stored) {
        return new ChatAttachment(
            message,
            attachmentType(stored.type()),
            stored.storageProvider().toUpperCase(Locale.ROOT),
            stored.storageKey(),
            blankToNull(stored.originalFilename()),
            stored.mimeType(),
            stored.fileSizeBytes(),
            stored.width(),
            stored.height(),
            blankToNull(stored.sha256()),
            null
        );
    }

    private ChatAttachmentType attachmentType(String value) {
        if (value == null || value.isBlank()) {
            return ChatAttachmentType.IMAGE;
        }
        try {
            return ChatAttachmentType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw invalidRequest("Unsupported attachment type.", Map.of("type", value));
        }
    }

    private Map<Long, List<ChatAttachment>> attachmentsByMessageId(List<ChatMessage> messages) {
        List<Long> messageIds = messages.stream()
            .map(ChatMessage::getId)
            .toList();
        if (messageIds.isEmpty()) {
            return Map.of();
        }
        return attachmentRepository.findByMessageIdInOrderByIdAsc(messageIds)
            .stream()
            .collect(Collectors.groupingBy(attachment -> attachment.getMessage().getId()));
    }

    private ChatThreadResponse toThreadResponse(ChatThread thread) {
        return new ChatThreadResponse(
            thread.getId(),
            thread.getTitle(),
            thread.getStatus().name(),
            thread.getMessageCount(),
            thread.getLastMessagePreview(),
            thread.getLastMessageAt().getEpochSecond(),
            thread.getCreatedAt().getEpochSecond(),
            thread.getUpdatedAt().getEpochSecond()
        );
    }

    private ChatMessageResponse toMessageResponse(ChatMessage message, List<ChatAttachment> attachments) {
        return new ChatMessageResponse(
            message.getId(),
            message.getThread().getId(),
            message.getRole().name(),
            message.getContent(),
            message.getContentJson(),
            attachments.stream()
                .map(this::toAttachmentResponse)
                .toList(),
            message.getCreatedAt().getEpochSecond()
        );
    }

    private ChatAttachmentResponse toAttachmentResponse(ChatAttachment attachment) {
        return new ChatAttachmentResponse(
            attachment.getId(),
            attachment.getType().name(),
            attachment.getStorageProvider(),
            attachment.getStorageKey(),
            attachment.getOriginalFilename(),
            attachment.getMimeType(),
            attachment.getFileSizeBytes(),
            attachment.getWidth(),
            attachment.getHeight(),
            attachment.getSha256(),
            attachment.getMetadataJson(),
            "/api/v1/chat/attachments/" + attachment.getId() + "/content",
            attachment.getCreatedAt().getEpochSecond()
        );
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

    private String normalizeTitle(String requestedTitle, String initialMessage) {
        String title = blankToNull(requestedTitle);
        if (title == null) {
            title = initialMessage.isBlank() ? "New chat" : initialMessage;
        }
        return truncate(title.replaceAll("\\s+", " ").trim(), MAX_TITLE_LENGTH);
    }

    private String normalizeContent(String content) {
        String normalized = content == null ? "" : content.trim();
        if (normalized.length() > MAX_CONTENT_LENGTH) {
            throw invalidRequest(
                "Message content is too long.",
                Map.of("maxLength", MAX_CONTENT_LENGTH)
            );
        }
        return normalized;
    }

    private String preview(String content, List<StoredChatAttachment> attachments) {
        if (!content.isBlank()) {
            return truncate(content.replaceAll("\\s+", " ").trim(), MAX_PREVIEW_LENGTH);
        }
        if (!attachments.isEmpty()) {
            return "[image]";
        }
        return null;
    }

    private List<MultipartFile> images(List<MultipartFile> images) {
        if (images == null) {
            return List.of();
        }
        return images.stream()
            .filter(file -> file != null && !file.isEmpty())
            .toList();
    }

    private Map<String, Object> parseJson(String json, String name) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<>() {
            });
        } catch (Exception exception) {
            throw invalidRequest("Invalid JSON field.", Map.of("parameter", name));
        }
    }

    private List<StoredChatAttachment> storeImages(Long userId, List<MultipartFile> images) {
        List<StoredChatAttachment> storedImages = new ArrayList<>();
        try {
            for (MultipartFile image : images) {
                storedImages.add(attachmentStorage.storeImage(userId, image));
            }
            return storedImages;
        } catch (RuntimeException exception) {
            deleteStored(storedImages);
            throw exception;
        }
    }

    private void deleteStored(List<StoredChatAttachment> storedAttachments) {
        for (StoredChatAttachment storedAttachment : storedAttachments) {
            attachmentStorage.delete(storedAttachment.storageProvider(), storedAttachment.storageKey());
        }
    }

    private String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private String truncate(String value, int maxLength) {
        if (value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, maxLength);
    }

    private Instant messageCreatedAt(ChatMessage message) {
        return message.getCreatedAt() == null ? Instant.now() : message.getCreatedAt();
    }

    private ChatApiException invalidRequest(String message, Map<String, Object> details) {
        return new ChatApiException(
            HttpStatus.BAD_REQUEST,
            "CHAT_INVALID_REQUEST",
            message,
            details
        );
    }
}
