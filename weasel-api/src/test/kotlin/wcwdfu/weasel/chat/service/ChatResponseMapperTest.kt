package wcwdfu.weasel.chat.service

import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatAttachmentType
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatMessageRole
import wcwdfu.weasel.chat.domain.ChatThread

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.chat.api.response.ChatAttachmentResponse
import wcwdfu.weasel.chat.domain.*
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant
import java.util.function.Function

class ChatResponseMapperTest {
    private val mapper = ChatResponseMapper()

    @Test
    fun messageResponseShouldIncludeUserTurnIndex() {
        val message = message(ChatMessageRole.USER)

        val response = mapper.toMessageResponse(message, mutableListOf<ChatAttachment>(), 18)

        Assertions.assertThat(response.userTurnIndex).isEqualTo(18)
    }

    @Test
    fun messageResponseShouldAllowNullUserTurnIndex() {
        val message = message(ChatMessageRole.ASSISTANT)

        val response = mapper.toMessageResponse(message, mutableListOf<ChatAttachment>())

        Assertions.assertThat(response.userTurnIndex).isNull()
    }

    @Test
    fun messageResponseShouldIncludeOriginalAttachmentFilename() {
        val message = message(ChatMessageRole.USER)
        val attachment = ChatAttachment(
            message,
            ChatAttachmentType.IMAGE,
            "LOCAL",
            "chat-attachments/display.jpg",
            "bitcoin chart 2026.png",
            "image/jpeg",
            1024L,
            640,
            480,
            "sha256",
            java.util.Map.of<String, Any?>()
        )
        ReflectionTestUtils.setField(attachment, "id", 200L)
        ReflectionTestUtils.setField(attachment, "createdAt", Instant.parse("2026-06-24T00:00:01Z"))

        val response = mapper.toMessageResponse(message, java.util.List.of<ChatAttachment>(attachment), 1)

        Assertions.assertThat<ChatAttachmentResponse?>(response.attachments).singleElement()
            .extracting<String?>(Function { item: ChatAttachmentResponse -> item.originalFilename })
            .isEqualTo("bitcoin chart 2026.png")

        attachment.requireImageReplacement()
        Assertions.assertThat<ChatAttachmentResponse?>(
            mapper.toMessageResponse(
                message,
                java.util.List.of<ChatAttachment>(attachment),
                1
            ).attachments
        ).isEmpty()
    }

    private fun message(role: ChatMessageRole?): ChatMessage {
        val user = UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        )
        ReflectionTestUtils.setField(user, "id", 1L)
        val thread = ChatThread(user, "thread")
        ReflectionTestUtils.setField(thread, "id", 10L)
        val message = ChatMessage(
            thread,
            if (role == ChatMessageRole.USER) user else null,
            role,
            "content",
            null
        )
        ReflectionTestUtils.setField(message, "id", 100L)
        ReflectionTestUtils.setField(message, "createdAt", Instant.parse("2026-06-24T00:00:00Z"))
        return message
    }
}
