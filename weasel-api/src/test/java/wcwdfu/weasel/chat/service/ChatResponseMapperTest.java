package wcwdfu.weasel.chat.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.chat.api.response.ChatMessageResponse;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.user.account.domain.UserAccount;

class ChatResponseMapperTest {

    private final ChatResponseMapper mapper = new ChatResponseMapper();

    @Test
    void messageResponseShouldIncludeUserTurnIndex() {
        ChatMessage message = message(ChatMessageRole.USER);

        ChatMessageResponse response = mapper.toMessageResponse(message, List.of(), 18);

        assertThat(response.userTurnIndex()).isEqualTo(18);
    }

    @Test
    void messageResponseShouldAllowNullUserTurnIndex() {
        ChatMessage message = message(ChatMessageRole.ASSISTANT);

        ChatMessageResponse response = mapper.toMessageResponse(message, List.of());

        assertThat(response.userTurnIndex()).isNull();
    }

    @Test
    void messageResponseShouldIncludeOriginalAttachmentFilename() {
        ChatMessage message = message(ChatMessageRole.USER);
        ChatAttachment attachment = new ChatAttachment(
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
            Map.of()
        );
        ReflectionTestUtils.setField(attachment, "id", 200L);
        ReflectionTestUtils.setField(attachment, "createdAt", Instant.parse("2026-06-24T00:00:01Z"));

        ChatMessageResponse response = mapper.toMessageResponse(message, List.of(attachment), 1);

        assertThat(response.attachments()).singleElement()
            .extracting(item -> item.originalFilename())
            .isEqualTo("bitcoin chart 2026.png");

        attachment.requireImageReplacement();
        assertThat(mapper.toMessageResponse(message, List.of(attachment), 1).attachments()).isEmpty();
    }

    private ChatMessage message(ChatMessageRole role) {
        UserAccount user = new UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        );
        ReflectionTestUtils.setField(user, "id", 1L);
        ChatThread thread = new ChatThread(user, "thread");
        ReflectionTestUtils.setField(thread, "id", 10L);
        ChatMessage message = new ChatMessage(
            thread,
            role == ChatMessageRole.USER ? user : null,
            role,
            "content",
            null
        );
        ReflectionTestUtils.setField(message, "id", 100L);
        ReflectionTestUtils.setField(message, "createdAt", Instant.parse("2026-06-24T00:00:00Z"));
        return message;
    }
}
