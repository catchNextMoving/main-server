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
    void serializesAnalysisSearchRequestContract() throws Exception {
        ChartSearchRequest request = request(Map.of(
            "search_options",
            Map.of(
                "window_size", 96,
                "distance_metric", "l2",
                "top_k", 30
            )
        ));

        JsonNode json = OBJECT_MAPPER.readTree(OBJECT_MAPPER.writeValueAsString(SearchEngineSearchRequest.from(request)));

        assertThat(json.path("request_id").asText()).isEqualTo("100");
        assertThat(json.path("thread_id").asText()).isEqualTo("10");
        assertThat(json.path("user_message_id").asText()).isEqualTo("20");
        assertThat(json.path("image_ref").asText()).isEqualTo("30");
        assertThat(json.path("prompt_text").asText()).isEqualTo("find similar setup");
        assertThat(json.path("search_options").path("search_profile").asText()).isEqualTo("fixed_window");
        assertThat(json.path("search_options").path("window_size").asInt()).isEqualTo(96);
        assertThat(json.path("search_options").path("distance_metric").asText()).isEqualTo("l2");
        assertThat(json.path("search_options").path("top_k").asInt()).isEqualTo(30);
        assertThat(json.path("search_options").path("filters").path("market_types").isArray()).isTrue();
        assertThat(json.path("search_options").path("filters").path("timeframe_mode").asText())
            .isEqualTo("ANY_TIMEFRAME");
        assertThat(json.path("search_options").path("filters").path("symbol_mode").asText())
            .isEqualTo("ANY_SYMBOL");
        assertThat(json.path("search_options").path("filters").path("asset_scope").asText())
            .isEqualTo("ANY_ASSET_CLASS");
        assertThat(json.path("search_options").path("filters").path("instrument_type_scope").asText())
            .isEqualTo("ANY");
        assertThat(json.has("searchPreferences")).isFalse();
    }

    @Test
    void forwardsSearchScopePreferencesToSearchEngineFilters() throws Exception {
        ChartSearchRequest request = request(Map.of());
        ReflectionTestUtils.setField(request, "timeframeMode", ChartSearchTimeframeMode.EXACT_TIMEFRAME);
        ReflectionTestUtils.setField(request, "symbolMode", ChartSearchSymbolMode.SAME_SYMBOL_ONLY);
        ReflectionTestUtils.setField(request, "assetScope", ChartSearchAssetScope.SAME_ASSET_CLASS);
        ReflectionTestUtils.setField(request, "instrumentTypeScope", ChartSearchInstrumentTypeScope.SAME_INSTRUMENT_TYPE);

        JsonNode filters = OBJECT_MAPPER
            .readTree(OBJECT_MAPPER.writeValueAsString(SearchEngineSearchRequest.from(request)))
            .path("search_options")
            .path("filters");

        assertThat(filters.path("timeframe_mode").asText()).isEqualTo("EXACT_TIMEFRAME");
        assertThat(filters.path("symbol_mode").asText()).isEqualTo("SAME_SYMBOL_ONLY");
        assertThat(filters.path("asset_scope").asText()).isEqualTo("SAME_ASSET_CLASS");
        assertThat(filters.path("instrument_type_scope").asText()).isEqualTo("SAME_INSTRUMENT_TYPE");
    }

    @Test
    void omitsWindowSizeWhenItWasNotExplicitlyProvided() throws Exception {
        ChartSearchRequest request = request(Map.of());

        JsonNode searchOptions = OBJECT_MAPPER
            .readTree(OBJECT_MAPPER.writeValueAsString(SearchEngineSearchRequest.from(request)))
            .path("search_options");

        assertThat(searchOptions.has("window_size")).isFalse();
        assertThat(searchOptions.path("search_profile").asText()).isEqualTo("fixed_window");
        assertThat(searchOptions.path("top_k").asInt()).isEqualTo(20);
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
