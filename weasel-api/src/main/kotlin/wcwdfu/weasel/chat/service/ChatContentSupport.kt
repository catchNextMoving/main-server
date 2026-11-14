package wcwdfu.weasel.chat.service

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.multipart.MultipartFile
import tools.jackson.core.type.TypeReference
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.storage.StoredChatAttachment
import java.time.Instant

@Component
class ChatContentSupport(private val objectMapper: ObjectMapper) {
    fun normalizeTitle(requestedTitle: String?, initialMessage: String): String {
        var title = blankToNull(requestedTitle)
        if (title == null) title = if (initialMessage.isJavaBlank()) "New chat" else initialMessage
        return truncate(title.replace("\\s+".toRegex(), " ").trim { it <= ' ' }, MAX_TITLE_LENGTH)
    }

    fun normalizeEditableTitle(requestedTitle: String?): String {
        val title = blankToNull(requestedTitle)
        if (title == null) {
            throw invalidRequest("title is required.", java.util.Map.of<String, Any?>("parameter", "title"))
        }
        val normalized: String = title.replace("\\s+".toRegex(), " ").trim { it <= ' ' }
        if (codePointLength(normalized) > MAX_TITLE_LENGTH) {
            throw invalidRequest("Chat thread title is too long.", java.util.Map.of<String, Any?>("maxLength", MAX_TITLE_LENGTH))
        }
        return normalized
    }

    fun normalizeContent(content: String?): String {
        val normalized = if (content == null) "" else content.trim { it <= ' ' }
        if (codePointLength(normalized) > MAX_CONTENT_LENGTH) {
            throw invalidRequest("Message content is too long.", java.util.Map.of<String, Any?>("maxLength", MAX_CONTENT_LENGTH))
        }
        return normalized
    }

    fun preview(content: String, attachments: MutableList<StoredChatAttachment>): String? {
        if (!content.isJavaBlank()) {
            return truncate(content.replace("\\s+".toRegex(), " ").trim { it <= ' ' }, MAX_PREVIEW_LENGTH)
        }
        if (!attachments.isEmpty()) return "[image]"
        return null
    }

    fun images(images: List<MultipartFile?>?): MutableList<MultipartFile> {
        if (images == null) return mutableListOf<MultipartFile>()
        return images.filterNotNull().stream()
            .filter { file -> !file.isEmpty() }
            .toList()
    }

    fun parseJson(json: String?, name: String): MutableMap<String, Any?>? {
        if (json == null || json.isJavaBlank()) return null
        try {
            return objectMapper.readValue<MutableMap<String, Any?>?>(
                json,
                object : TypeReference<MutableMap<String, Any?>?>() {
                })
        } catch (exception: Exception) {
            throw invalidRequest("Invalid JSON field.", java.util.Map.of<String, Any?>("parameter", name))
        }
    }

    fun messageCreatedAt(message: ChatMessage): Instant? {
        return if (message.createdAt == null) Instant.now() else message.createdAt
    }

    private fun blankToNull(value: String?): String? {
        if (value == null || value.isJavaBlank()) return null
        return value.trim { it <= ' ' }
    }

    private fun truncate(value: String, maxLength: Int): String {
        if (codePointLength(value) <= maxLength) return value
        return value.substring(0, value.offsetByCodePoints(0, maxLength))
    }

    private fun codePointLength(value: String): Int { return value.codePointCount(0, value.length) }

    private fun invalidRequest(message: String?, details: MutableMap<String, Any?>?): ChatApiException {
        return ChatApiException(HttpStatus.BAD_REQUEST, "CHAT_INVALID_REQUEST", message, details)
    }

    companion object {
        private const val MAX_TITLE_LENGTH = 120
        private const val MAX_PREVIEW_LENGTH = 200
        private const val MAX_CONTENT_LENGTH = 20000
    }
}
