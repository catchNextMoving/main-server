package wcwdfu.weasel.chat.service;

import java.util.List;
import org.springframework.stereotype.Component;
import wcwdfu.weasel.chat.api.response.ChatAttachmentResponse;
import wcwdfu.weasel.chat.api.response.ChatMessageResponse;
import wcwdfu.weasel.chat.api.response.ChatThreadResponse;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatThread;

@Component
public class ChatResponseMapper {

    public ChatThreadResponse toThreadResponse(ChatThread thread) {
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

    public ChatMessageResponse toMessageResponse(ChatMessage message, List<ChatAttachment> attachments) {
        return toMessageResponse(message, attachments, null);
    }

    public ChatMessageResponse toMessageResponse(
        ChatMessage message,
        List<ChatAttachment> attachments,
        Integer userTurnIndex
    ) {
        return new ChatMessageResponse(
            message.getId(),
            message.getThread().getId(),
            message.getRole().name(),
            userTurnIndex,
            message.getContent(),
            message.getContentJson(),
            attachments.stream()
                .filter(attachment -> !attachment.isImageReplacementRequired())
                .map(this::toAttachmentResponse)
                .toList(),
            message.getCreatedAt().getEpochSecond()
        );
    }

    public ChatAttachmentResponse toAttachmentResponse(ChatAttachment attachment) {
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
}
