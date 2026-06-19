package wcwdfu.weasel.search.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.search.domain.ChartSearchAssetScope;
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope;
import wcwdfu.weasel.search.domain.ChartSearchMode;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode;
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode;
import wcwdfu.weasel.user.account.domain.UserAccount;

class SearchEngineSearchRequestTest {

    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder()
        .findAndAddModules()
        .build();

    @Test
    void serializesOnlyDocumentedSearchPreferenceFields() throws Exception {
        ChartSearchRequest request = request(Map.of("searchProfile", "multi_scale"));

        JsonNode json = OBJECT_MAPPER.readTree(OBJECT_MAPPER.writeValueAsString(SearchEngineSearchRequest.from(request)));

        assertThat(json.path("searchPreferences").path("searchProfile").asText()).isEqualTo("multi_scale");
        assertThat(json.path("searchPreferences").path("timeframeMode").asText()).isEqualTo("ANY_TIMEFRAME");
        assertThat(json.path("searchPreferences").has("rawSettings")).isFalse();
    }

    private ChartSearchRequest request(Map<String, Object> searchSettingsJson) {
        UserAccount user = user();
        ChatThread thread = thread(user);
        ChatMessage userMessage = message(thread, user);
        ChatAttachment attachment = attachment(userMessage);
        ChartSearchRequest request = new ChartSearchRequest(
            user,
            thread,
            userMessage,
            attachment,
            ChartSearchMode.IMAGE_WITH_PROMPT,
            null,
            ChartSearchAssetScope.ANY_ASSET_CLASS,
            ChartSearchInstrumentTypeScope.ANY,
            ChartSearchTimeframeMode.ANY_TIMEFRAME,
            null,
            ChartSearchSymbolMode.ANY_SYMBOL,
            null,
            "find similar setup",
            20,
            0,
            searchSettingsJson
        );
        ReflectionTestUtils.setField(request, "id", 100L);
        return request;
    }

    private UserAccount user() {
        UserAccount user = new UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.parse("2026-06-13T00:00:00Z")
        );
        ReflectionTestUtils.setField(user, "id", 1L);
        return user;
    }

    private ChatThread thread(UserAccount user) {
        ChatThread thread = new ChatThread(user, "thread");
        ReflectionTestUtils.setField(thread, "id", 10L);
        return thread;
    }

    private ChatMessage message(ChatThread thread, UserAccount user) {
        ChatMessage message = new ChatMessage(thread, user, ChatMessageRole.USER, "", null);
        ReflectionTestUtils.setField(message, "id", 20L);
        ReflectionTestUtils.setField(message, "createdAt", Instant.parse("2026-06-13T00:00:00Z"));
        return message;
    }

    private ChatAttachment attachment(ChatMessage message) {
        ChatAttachment attachment = new ChatAttachment(
            message,
            ChatAttachmentType.IMAGE,
            "LOCAL",
            "chat-attachments/test/display.jpg",
            "chart.png",
            "image/jpeg",
            100L,
            100,
            100,
            "sha256",
            null
        );
        ReflectionTestUtils.setField(attachment, "id", 30L);
        return attachment;
    }
}
