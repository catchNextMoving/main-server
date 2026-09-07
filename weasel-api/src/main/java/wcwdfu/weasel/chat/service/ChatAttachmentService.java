package wcwdfu.weasel.chat.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.infra.ChatAttachmentRepository;
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage;
import wcwdfu.weasel.chat.storage.ImageStorageOptions;
import wcwdfu.weasel.chat.storage.StoredChatAttachment;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;

@Service
public class ChatAttachmentService {

    private final ChatAttachmentRepository attachmentRepository;
    private final ChatAttachmentStorage attachmentStorage;

    public ChatAttachmentService(
        ChatAttachmentRepository attachmentRepository,
        ChatAttachmentStorage attachmentStorage
    ) {
        this.attachmentRepository = attachmentRepository;
        this.attachmentStorage = attachmentStorage;
    }

    public StoredChatAttachmentContent content(Long userId, Long attachmentId, String variant) {
        ChatAttachment attachment = attachmentRepository.findByIdAndMessageThreadUserAccountId(
                attachmentId,
                userId
            )
            .filter(candidate -> !candidate.isImageReplacementRequired())
            .orElseThrow(() -> new ChatApiException(
                HttpStatus.NOT_FOUND,
                "CHAT_ATTACHMENT_NOT_FOUND",
                "Chat attachment was not found.",
                Map.of("attachmentId", attachmentId)
            ));
        AttachmentVariant attachmentVariant = resolveVariant(attachment, variant);
        return attachmentStorage.load(
            attachment.getStorageProvider(),
            attachmentVariant.storageKey(),
            attachmentVariant.mimeType(),
            attachmentVariant.fileSizeBytes()
        );
    }

    public List<StoredChatAttachment> storeImages(Long userId, List<MultipartFile> images) {
        List<StoredChatAttachment> storedImages = new ArrayList<>();
        try {
            for (MultipartFile image : images) {
                ImageStorageOptions options = storedImages.isEmpty()
                    ? ImageStorageOptions.withHighQualityVariant()
                    : ImageStorageOptions.standard();
                storedImages.add(attachmentStorage.storeImage(userId, image, options));
            }
            return storedImages;
        } catch (RuntimeException exception) {
            deleteStored(storedImages);
            throw exception;
        }
    }

    public List<ChatAttachment> saveAttachments(ChatMessage message, List<StoredChatAttachment> storedAttachments) {
        List<ChatAttachment> attachments = storedAttachments.stream()
            .map(stored -> toAttachment(message, stored))
            .toList();
        if (!attachments.isEmpty()) {
            attachmentRepository.saveAll(attachments);
        }
        attachmentRepository.flush();
        return attachments;
    }

    public Map<Long, List<ChatAttachment>> attachmentsByMessageId(Collection<Long> messageIds) {
        if (messageIds.isEmpty()) {
            return Map.of();
        }
        return attachmentRepository.findByMessageIdInOrderByIdAsc(messageIds)
            .stream()
            .collect(Collectors.groupingBy(attachment -> attachment.getMessage().getId()));
    }

    public List<ChatAttachment> attachmentsForMessage(Long messageId) {
        return attachmentRepository.findByMessageIdInOrderByIdAsc(List.of(messageId));
    }

    public void deleteStoredForThreadAfterCommit(Long threadId) {
        Set<StorageReference> references = new LinkedHashSet<>();
        for (ChatAttachment attachment : attachmentRepository.findByMessageThreadIdOrderByIdAsc(threadId)) {
            references.addAll(storageReferences(attachment));
        }
        if (references.isEmpty()) {
            return;
        }

        Runnable cleanup = () -> references.forEach(reference ->
            attachmentStorage.delete(reference.storageProvider(), reference.storageKey())
        );
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            cleanup.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                cleanup.run();
            }
        });
    }

    public void deleteStored(List<StoredChatAttachment> storedAttachments) {
        for (StoredChatAttachment storedAttachment : storedAttachments) {
            if (storedAttachment.storageKeys() == null || storedAttachment.storageKeys().isEmpty()) {
                attachmentStorage.delete(storedAttachment.storageProvider(), storedAttachment.storageKey());
                continue;
            }
            for (String storageKey : storedAttachment.storageKeys()) {
                attachmentStorage.delete(storedAttachment.storageProvider(), storageKey);
            }
        }
    }

    public void deleteStoredContent(ChatAttachment attachment) {
        for (StorageReference reference : storageReferences(attachment)) {
            attachmentStorage.delete(reference.storageProvider(), reference.storageKey());
        }
    }

    private Set<StorageReference> storageReferences(ChatAttachment attachment) {
        Set<StorageReference> references = new LinkedHashSet<>();
        references.add(new StorageReference(attachment.getStorageProvider(), attachment.getStorageKey()));

        Object variantsObject = attachment.getMetadataJson() == null
            ? null
            : attachment.getMetadataJson().get("variants");
        if (!(variantsObject instanceof Map<?, ?> variants)) {
            return references;
        }
        for (Object variantObject : variants.values()) {
            if (!(variantObject instanceof Map<?, ?> variant)) {
                continue;
            }
            String storageKey = stringValue(variant.get("storageKey"));
            if (storageKey != null) {
                references.add(new StorageReference(attachment.getStorageProvider(), storageKey));
            }
        }
        return references;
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
            stored.metadataJson()
        );
    }

    private AttachmentVariant resolveVariant(ChatAttachment attachment, String requestedVariant) {
        String variant = requestedVariant == null || requestedVariant.isBlank()
            ? "display"
            : requestedVariant.trim().toLowerCase(Locale.ROOT);
        if ("display".equals(variant)) {
            return new AttachmentVariant(
                attachment.getStorageKey(),
                attachment.getMimeType(),
                attachment.getFileSizeBytes()
            );
        }
        if (!"preview".equals(variant)) {
            throw new ChatApiException(
                HttpStatus.BAD_REQUEST,
                "CHAT_INVALID_ATTACHMENT_VARIANT",
                "Unsupported attachment variant.",
                Map.of("variant", requestedVariant)
            );
        }

        Object variantsObject = attachment.getMetadataJson() == null
            ? null
            : attachment.getMetadataJson().get("variants");
        if (!(variantsObject instanceof Map<?, ?> variants)) {
            throw variantNotFound(attachment.getId(), variant);
        }
        Object previewObject = variants.get("preview");
        if (!(previewObject instanceof Map<?, ?> preview)) {
            throw variantNotFound(attachment.getId(), variant);
        }
        String storageKey = stringValue(preview.get("storageKey"));
        String mimeType = stringValue(preview.get("mimeType"));
        Long fileSizeBytes = longValue(preview.get("fileSizeBytes"));
        if (storageKey == null || mimeType == null || fileSizeBytes == null) {
            throw variantNotFound(attachment.getId(), variant);
        }
        return new AttachmentVariant(storageKey, mimeType, fileSizeBytes);
    }

    private ChatApiException variantNotFound(Long attachmentId, String variant) {
        return new ChatApiException(
            HttpStatus.NOT_FOUND,
            "CHAT_ATTACHMENT_VARIANT_NOT_FOUND",
            "Chat attachment variant was not found.",
            Map.of("attachmentId", attachmentId, "variant", variant)
        );
    }

    private String stringValue(Object value) {
        if (value == null) {
            return null;
        }
        String string = value.toString();
        return string.isBlank() ? null : string;
    }

    private Long longValue(Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String string && !string.isBlank()) {
            try {
                return Long.parseLong(string);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private ChatAttachmentType attachmentType(String value) {
        if (value == null || value.isBlank()) {
            return ChatAttachmentType.IMAGE;
        }
        try {
            return ChatAttachmentType.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new ChatApiException(
                HttpStatus.BAD_REQUEST,
                "CHAT_INVALID_REQUEST",
                "Unsupported attachment type.",
                Map.of("type", value)
            );
        }
    }

    private String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    private record AttachmentVariant(
        String storageKey,
        String mimeType,
        long fileSizeBytes
    ) {
    }

    private record StorageReference(
        String storageProvider,
        String storageKey
    ) {
    }
}
