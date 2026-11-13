package wcwdfu.weasel.chat.service

import org.springframework.stereotype.Component
import wcwdfu.weasel.chat.api.response.ChatAttachmentResponse
import wcwdfu.weasel.chat.api.response.ChatMessageResponse
import wcwdfu.weasel.chat.api.response.ChatThreadResponse
import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatThread

@Component
class ChatResponseMapper {
    fun toThreadResponse(thread: ChatThread): ChatThreadResponse {
        return ChatThreadResponse(
            thread.id,
            thread.title,
            thread.status!!.name,
            thread.messageCount,
            thread.lastMessagePreview,
            thread.lastMessageAt!!.getEpochSecond(),
            thread.createdAt!!.getEpochSecond(),
            thread.updatedAt!!.getEpochSecond()
        )
    }

    @kotlin.jvm.JvmOverloads
    fun toMessageResponse(
        message: ChatMessage,
        attachments: MutableList<ChatAttachment>,
        userTurnIndex: Int? = null
    ): ChatMessageResponse {
        return ChatMessageResponse(
            message.id,
            message.thread!!.id,
            message.role!!.name,
            userTurnIndex,
            message.content,
            message.contentJson,
            attachments.stream()
                .filter { attachment: ChatAttachment -> !attachment.isImageReplacementRequired }
                .map<ChatAttachmentResponse> { attachment: ChatAttachment -> this.toAttachmentResponse(attachment) }
                .toList(),
            message.createdAt!!.getEpochSecond()
        )
    }

    fun toAttachmentResponse(attachment: ChatAttachment): ChatAttachmentResponse {
        return ChatAttachmentResponse(
            attachment.id,
            attachment.type!!.name,
            attachment.storageProvider,
            attachment.storageKey,
            attachment.originalFilename,
            attachment.mimeType,
            attachment.fileSizeBytes,
            attachment.width,
            attachment.height,
            attachment.sha256,
            attachment.metadataJson,
            "/api/v1/chat/attachments/" + attachment.id + "/content",
            attachment.createdAt!!.getEpochSecond()
        )
    }
}
