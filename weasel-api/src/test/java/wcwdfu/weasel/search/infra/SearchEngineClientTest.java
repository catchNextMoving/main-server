package wcwdfu.weasel.search.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.search.config.SearchEngineProperties;
import wcwdfu.weasel.search.domain.ChartSearchAssetScope;
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope;
import wcwdfu.weasel.search.domain.ChartSearchMarketScope;
import wcwdfu.weasel.search.domain.ChartSearchMode;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode;
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode;
import wcwdfu.weasel.user.account.domain.UserAccount;

class SearchEngineClientTest {

    @Test
    void searchShouldSendRequestAndImageMultipartParts() throws IOException {
        AtomicReference<CapturedRequest> captured = new AtomicReference<>();
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange -> {
            captured.set(CapturedRequest.from(exchange));
            respond(exchange, 200, """
                {
                  "status": "ok",
                  "request_id": "100",
                  "search_profile": "fixed_window",
                  "query_source": "image",
                  "query": null,
                  "search_options": null,
                  "warnings": [],
                  "missing_fields": [],
                  "results": []
                }
                """);
        })) {
            SearchEngineClient client = client(server);

            SearchEngineSearchResponse response = client.search(request(), imageContent());

            assertThat(response.status()).isEqualTo("ok");
            assertThat(captured.get().path()).isEqualTo("/api/v1/searches");
            assertThat(captured.get().contentType()).startsWith("multipart/form-data");
            assertThat(captured.get().body()).contains("name=\"request\"");
            assertThat(captured.get().body()).contains("Content-Type: application/json");
            assertThat(captured.get().body()).contains("\"request_id\":\"100\"");
            assertThat(captured.get().body()).contains("name=\"image\"; filename=\"chart.png\"");
            assertThat(captured.get().body()).contains("Content-Type: image/png");
        }
    }

    @Test
    void inputPatternShouldSendRequestAndImageMultipartParts() throws IOException {
        AtomicReference<CapturedRequest> captured = new AtomicReference<>();
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange -> {
            captured.set(CapturedRequest.from(exchange));
            respond(exchange, 200, """
                {
                  "status": "ok",
                  "request_id": "100",
                  "input_pattern": {"symbol": "BTCUSDT"},
                  "search_context": {"featureVersion": "chart-window-v1"},
                  "warnings": [],
                  "missing_fields": []
                }
                """);
        })) {
            SearchEngineClient client = client(server);

            SearchEngineSearchResponse response = client.inputPattern(
                SearchEngineSearchRequest.from(request()),
                "chart.png",
                imageContent()
            );

            assertThat(response.inputPattern().symbol()).isEqualTo("BTCUSDT");
            assertThat(response.searchContext()).containsEntry("featureVersion", "chart-window-v1");
            assertThat(captured.get().path()).isEqualTo("/api/v1/searches/input-pattern");
            assertThat(captured.get().contentType()).startsWith("multipart/form-data");
            assertThat(captured.get().body()).contains("name=\"request\"");
            assertThat(captured.get().body()).contains("name=\"image\"; filename=\"chart.png\"");
        }
    }

    @Test
    void resultsShouldSendInputPatternAndSearchContextJsonBody() throws IOException {
        AtomicReference<CapturedRequest> captured = new AtomicReference<>();
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange -> {
            captured.set(CapturedRequest.from(exchange));
            respond(exchange, 200, """
                {
                  "status": "ok",
                  "request_id": "100",
                  "result_set": {
                    "status": "succeeded",
                    "resultCount": 0,
                    "chartPreviewLimit": 4,
                    "results": []
                  },
                  "warnings": [],
                  "missing_fields": []
                }
                """);
        })) {
            SearchEngineClient client = client(server);
            SearchEngineSearchResponse response = client.results(preparedResultsRequest());

            assertThat(response.resultSet()).containsEntry("resultCount", 0);
            assertThat(captured.get().path()).isEqualTo("/api/v1/searches/results");
            assertThat(captured.get().contentType()).startsWith("application/json");
            assertThat(captured.get().body()).contains("\"request_id\":\"100\"");
            assertThat(captured.get().body()).contains("\"symbol\":\"BTCUSDT\"");
            assertThat(captured.get().body()).contains("\"search_context\":{\"featureVersion\":\"chart-window-v1\"}");
            assertThat(captured.get().body()).contains("\"search_options\"");
        }
    }

    @Test
    void searchShouldMapUnprocessableSearchEngineError() throws IOException {
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange -> respond(exchange, 422, """
            {"detail":[{"type":"missing","loc":["body","request"],"msg":"Field required","input":null}]}
            """))) {
            SearchEngineClient client = client(server);

            assertThatThrownBy(() -> client.search(request(), imageContent()))
                .isInstanceOf(SearchEngineRequestException.class)
                .hasMessage("검색 요청 형식이 잘못되었습니다.")
                .extracting("errorCode")
                .isEqualTo("SEARCH_ENGINE_INVALID_REQUEST");
        }
    }

    private SearchEngineClient client(TestSearchEngineServer server) {
        return new SearchEngineClient(
            new SearchEngineProperties(server.baseUrl(), 5),
            new ObjectMapper().registerModule(new JavaTimeModule())
        );
    }

    private SearchEngineResultsRequest preparedResultsRequest() {
        return new SearchEngineResultsRequest(
            "100",
            new ChartSearchInputPattern(
                null,
                null,
                "BTCUSDT",
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null
            ),
            Map.of("featureVersion", "chart-window-v1"),
            new SearchEngineSearchRequest.SearchOptions(
                "fixed_window",
                48,
                "l2",
                20,
                new SearchEngineSearchRequest.Filters(
                    List.of(),
                    "ANY_TIMEFRAME",
                    "ANY_SYMBOL",
                    "ANY_ASSET_CLASS",
                    "ANY",
                    null,
                    null,
                    List.of(),
                    null,
                    null,
                    null,
                    null
                ),
                new SearchEngineSearchRequest.RerankWeights(0.3, 0.3, 0.2, 0.15, 0.05)
            )
        );
    }

    private ChartSearchRequest request() {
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
        ChatMessage userMessage = new ChatMessage(thread, user, ChatMessageRole.USER, "find similar", null);
        ReflectionTestUtils.setField(userMessage, "id", 20L);
        ChatAttachment attachment = new ChatAttachment(
            userMessage,
            ChatAttachmentType.IMAGE,
            "LOCAL",
            "storage/chat.png",
            "chart.png",
            "image/png",
            10L,
            100,
            100,
            "sha256",
            null
        );
        ReflectionTestUtils.setField(attachment, "id", 30L);
        ChartSearchRequest request = new ChartSearchRequest(
            user,
            thread,
            userMessage,
            attachment,
            ChartSearchMode.IMAGE_WITH_PROMPT,
            ChartSearchMarketScope.FUTURES_AND_SPOT,
            ChartSearchAssetScope.ANY_ASSET_CLASS,
            ChartSearchInstrumentTypeScope.ANY,
            ChartSearchTimeframeMode.ANY_TIMEFRAME,
            null,
            ChartSearchSymbolMode.ANY_SYMBOL,
            null,
            "find similar",
            20,
            0,
            Map.of("searchProfile", "fixed_window")
        );
        ReflectionTestUtils.setField(request, "id", 100L);
        return request;
    }

    private StoredChatAttachmentContent imageContent() {
        return new StoredChatAttachmentContent(
            new ByteArrayResource("fake-image".getBytes(StandardCharsets.UTF_8)),
            "image/png",
            10L
        );
    }

    private static void respond(HttpExchange exchange, int statusCode, String body) throws IOException {
        byte[] response = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().put("Content-Type", List.of("application/json"));
        exchange.sendResponseHeaders(statusCode, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }

    private record CapturedRequest(String path, String contentType, String body) {

        static CapturedRequest from(HttpExchange exchange) throws IOException {
            return new CapturedRequest(
                exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders().getFirst("Content-Type"),
                new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1)
            );
        }
    }

    private interface Handler {
        void handle(HttpExchange exchange) throws IOException;
    }

    private static final class TestSearchEngineServer implements AutoCloseable {

        private final HttpServer server;

        private TestSearchEngineServer(HttpServer server) {
            this.server = server;
        }

        static TestSearchEngineServer start(Handler handler) throws IOException {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/api/v1/searches", exchange -> handler.handle(exchange));
            server.createContext("/api/v1/searches/input-pattern", exchange -> handler.handle(exchange));
            server.createContext("/api/v1/searches/results", exchange -> handler.handle(exchange));
            server.start();
            return new TestSearchEngineServer(server);
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
