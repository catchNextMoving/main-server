package wcwdfu.weasel.search.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler;
import io.micrometer.observation.ObservationRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent;
import wcwdfu.weasel.search.config.SearchEngineProperties;
import wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions;
import wcwdfu.weasel.search.domain.ChartSearchAssetScope;
import wcwdfu.weasel.search.domain.ChartSearchErrorCode;
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope;
import wcwdfu.weasel.search.domain.ChartSearchMarketScope;
import wcwdfu.weasel.search.domain.ChartSearchMode;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;
import wcwdfu.weasel.search.domain.ChartSearchSourceChart;
import wcwdfu.weasel.search.domain.ChartSearchSourceDateRange;
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode;
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.AccountTier;

class SearchEngineClientTest {

    @Test
    void guestCallsDoNotRetryRetryableFailures() throws IOException {
        AtomicInteger attempts = new AtomicInteger();
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange -> {
            attempts.incrementAndGet();
            respond(exchange, 503, "{\"error\":{\"code\":\"IDEMPOTENCY_STORE_UNAVAILABLE\",\"message\":\"offline\"}}");
        })) {
            var client = client(server);
            assertThatThrownBy(() -> client.inputPatternOnce(SearchEngineSearchRequest.forGuest("guest-test", "v1"),
                "chart.png", imageContent(), java.time.Duration.ofSeconds(2))).isInstanceOf(SearchEngineRequestException.class);
            assertThat(attempts.get()).isEqualTo(1);
        }
    }

    @Test
    void guestReadTimeoutUsesRemainingBudgetWithoutRetry() throws IOException {
        AtomicInteger attempts = new AtomicInteger();
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange -> {
            attempts.incrementAndGet();
            delay(250);
            respond(exchange, 200, "{\"status\":\"not_found\",\"request_id\":\"guest-test\"}");
        })) {
            var client = client(server);
            assertThatThrownBy(() -> client.resultsOnce(new SearchEngineResultsRequest("guest-test", AccountTier.FREE,
                null, Map.of(), null), java.time.Duration.ofMillis(100)))
                .isInstanceOfSatisfying(SearchEngineRequestException.class, error ->
                    assertThat(error.publicErrorCode()).isEqualTo(ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT));
            assertThat(attempts.get()).isEqualTo(1);
        }
    }

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void imageReplacementIsReturnedWithoutRetryForBothSearchEndpoints(boolean progressive) throws IOException {
        AtomicInteger attempts = new AtomicInteger();
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange -> {
            attempts.incrementAndGet();
            respond(exchange, 200, """
                {
                  "status": "needs_clarification",
                  "warnings": [{"code": "image_replacement_required",
                    "message": "차트정보를 인식할 수 없습니다. 다른 이미지를 첨부해 주세요."}],
                  "missing_fields": ["image"]
                }
                """);
        })) {
            SearchEngineClient client = client(server);
            SearchEngineSearchResponse response = progressive
                ? client.inputPattern(SearchEngineSearchRequest.from(request()), "chart.png", imageContent())
                : client.search(request(), imageContent());

            assertThat(attempts.get()).isEqualTo(1);
            assertThat(response.status()).isEqualTo("needs_clarification");
            assertThat(response.missingFields()).containsExactly("image");
            assertThat(response.warnings()).singleElement().satisfies(warning -> {
                assertThat(warning.code()).isEqualTo("image_replacement_required");
                assertThat(warning.message()).isEqualTo("차트정보를 인식할 수 없습니다. 다른 이미지를 첨부해 주세요.");
            });
            assertThat(response.inputPattern()).isNull();
            assertThat(response.searchContext()).isNull();
            assertThat(response.resultSet()).isNull();
        }
    }

    @ParameterizedTest
    @CsvSource({"200", "400", "503"})
    void recordsHttpAttemptsWithBoundedUriAndStatus(int status) throws IOException {
        var meters = new SimpleMeterRegistry();
        var observations = ObservationRegistry.create();
        observations.observationConfig().observationHandler(
            new DefaultMeterObservationHandler(meters));
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange ->
            respond(exchange, status, "{\"status\":\"ok\"}"))) {
            SearchEngineClient client = new SearchEngineClient(
                new SearchEngineProperties(server.baseUrl(), 5, 5), JsonMapper.builder().build(), observations);
            if (status == 200) client.search(request(), imageContent());
            else assertThatThrownBy(() -> client.search(request(), imageContent())).isInstanceOf(RuntimeException.class);
            var timer = meters.get("http.client.requests")
                .tag("uri", "/api/v1/searches").tag("status", String.valueOf(status)).timer();
            assertThat(timer.count()).isEqualTo(1);
            assertThat(timer.getId().getTags()).noneSatisfy(tag ->
                assertThat(tag.getKey()).isIn("requestId", "userId", "image"));
        }
    }

    @Test
    void recordsConnectionFailureWithoutAnHttpResponse() throws IOException {
        var meters = new SimpleMeterRegistry();
        var observations = ObservationRegistry.create();
        observations.observationConfig().observationHandler(new DefaultMeterObservationHandler(meters));
        SearchEngineClient client = new SearchEngineClient(
            new SearchEngineProperties("http://127.0.0.1:" + unusedLoopbackPort(), 1, 1),
            JsonMapper.builder().build(), observations);
        assertThatThrownBy(() -> client.search(request(), imageContent())).isInstanceOf(RuntimeException.class);
        var timer = meters.get("http.client.requests").tag("uri", "/api/v1/searches").timer();
        assertThat(timer.count()).isEqualTo(1);
        assertThat(timer.getId().getTag("status")).doesNotMatch("[23]..");
    }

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
                  "input_pattern": {
                    "symbol": null,
                    "timeframe": null,
                    "sourceChart": {
                      "sourceType": "image",
                      "assetClass": "stock",
                      "instrumentName": "온코닉테라퓨틱스",
                      "symbol": null,
                      "exchange": "KRX",
                      "interval": "1d",
                      "dateRange": {
                        "start_time": "2025-08-07T00:00:00+09:00",
                        "end_time": "2026-08-06T00:00:00+09:00"
                      },
                      "instrumentType": "common_stock",
                      "productForm": "cash",
                      "chartType": "candlestick",
                      "confidence": 0.9,
                      "visibleTimeTicks": ["25/08/07", "08/06"],
                      "dateRangeIsInferred": true
                    }
                  },
                  "search_context": {
                    "featureVersion": "chart-window-v1",
                    "contextSchemaVersion": "search-context-v1",
                    "effectiveSearchOptionsHash": "effective-options-hash",
                    "sourceChart": {"sourceType": "image", "symbol": null, "exchange": "KRX"}
                  },
                  "effective_search_options": {
                    "search_profile": "fixed_window",
                    "window_size": 48,
                    "distance_metric": "l2",
                    "top_k": 20,
                    "filters": {
                      "market_types": [],
                      "timeframe_mode": "ANY_TIMEFRAME",
                      "symbol_mode": "ANY_SYMBOL",
                      "asset_scope": "ANY_ASSET_CLASS",
                      "instrument_type_scope": "ANY",
                      "product_form_scope": "ANY",
                      "exclude_symbols": []
                    },
                    "rerank_weights": {
                      "price_shape": 0.3,
                      "candle_shape": 0.3,
                      "wick": 0.2,
                      "volume_pattern": 0.15,
                      "volatility": 0.05
                    }
                  },
                  "effective_search_options_hash": "effective-options-hash",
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

            assertThat(response.inputPattern().symbol()).isNull();
            assertThat(response.inputPattern().timeframe()).isNull();
            assertThat(response.inputPattern().sourceChart()).isEqualTo(sourceChart());
            assertThat(response.inputPattern().sourceChart().productForm()).isEqualTo("cash");
            assertThat(response.searchContext()).containsEntry("featureVersion", "chart-window-v1");
            assertThat(response.effectiveSearchOptions().topK()).isEqualTo(20);
            assertThat(response.effectiveSearchOptionsHash()).isEqualTo("effective-options-hash");
            assertThat(captured.get().path()).isEqualTo("/api/v1/searches/input-pattern");
            assertThat(captured.get().body()).contains("\"account_tier\":\"FREE\"");
            assertThat(captured.get().idempotencyKey())
                .isEqualTo("chart-search:100:input-pattern");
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
            assertThat(captured.get().body()).contains("\"account_tier\":\"PAID\"");
            assertThat(captured.get().idempotencyKey()).isEqualTo("chart-search:100:results");
            assertThat(captured.get().contentType()).startsWith("application/json");
            assertThat(captured.get().body()).contains("\"request_id\":\"100\"");
            assertThat(captured.get().body()).contains("\"symbol\":\"BTCUSDT\"");
            assertThat(captured.get().body()).contains("\"input_pattern\"");
            assertThat(captured.get().body()).contains("\"sourceChart\"");
            assertThat(captured.get().body()).contains("\"exchange\":\"KRX\"");
            assertThat(captured.get().body()).contains("\"search_context\":{\"featureVersion\":\"chart-window-v1\",\"sourceChart\"");
            assertThat(captured.get().body()).contains("\"symbol\":null");
            assertThat(captured.get().body()).contains("\"start_time\":\"2025-08-06T15:00:00Z\"");
            assertThat(captured.get().body()).contains("\"start_time\":\"2025-08-07T00:00:00+09:00\"");
            assertThat(captured.get().body()).contains("\"visibleTimeTicks\":[\"25/08/07\",\"08/06\"]");
            assertThat(captured.get().body()).contains("\"search_options\"");
        }
    }

    @ParameterizedTest
    @CsvSource({
        "400, INVALID_REQUEST, Search engine rejected the request.",
        "422, INVALID_REQUEST, Search engine rejected the request.",
        "404, UNKNOWN_SEARCH_ERROR, Search engine request failed.",
        "500, SEARCH_ENGINE_UNAVAILABLE, Search engine returned a server error.",
        "503, SEARCH_ENGINE_UNAVAILABLE, Search engine returned a server error."
    })
    void searchShouldPreserveHttpErrorMapping(
        int statusCode,
        ChartSearchErrorCode expectedErrorCode,
        String expectedDiagnosticMessage
    ) throws IOException {
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange -> respond(exchange, statusCode, """
            {"detail":[{"type":"missing","loc":["body","request"],"msg":"Field required","input":null}]}
            """))) {
            SearchEngineClient client = client(server);

            assertThatThrownBy(() -> client.search(request(), imageContent()))
                .isInstanceOf(SearchEngineRequestException.class)
                .hasMessage(expectedDiagnosticMessage)
                .extracting("errorCode")
                .isEqualTo(expectedErrorCode);
        }
    }

    @Test
    void progressiveRequestShouldRetryRequestInProgressWithTheSameKey() throws IOException {
        AtomicInteger attempts = new AtomicInteger();
        List<String> idempotencyKeys = new ArrayList<>();
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange -> {
            idempotencyKeys.add(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            if (attempts.incrementAndGet() == 1) {
                exchange.getResponseHeaders().set("Retry-After", "0");
                respond(exchange, 409, """
                    {"status":"error","error":{"code":"REQUEST_IN_PROGRESS","message":"running"}}
                    """);
                return;
            }
            respond(exchange, 200, """
                {"status":"ok","request_id":"100","result_set":{"status":"succeeded","resultCount":0,"results":[]},"warnings":[],"missing_fields":[]}
                """);
        })) {
            SearchEngineSearchResponse response = client(server).results(preparedResultsRequest());

            assertThat(response.status()).isEqualTo("ok");
            assertThat(attempts).hasValue(2);
            assertThat(idempotencyKeys).containsOnly("chart-search:100:results");
        }
    }

    @Test
    void progressiveRequestShouldFailAfterIdempotencyStoreRetryExhaustion() throws IOException {
        AtomicInteger attempts = new AtomicInteger();
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange -> {
            attempts.incrementAndGet();
            exchange.getResponseHeaders().set("Retry-After", "0");
            respond(exchange, 503, """
                {"status":"error","error":{"code":"IDEMPOTENCY_STORE_UNAVAILABLE","message":"down"}}
                """);
        })) {
            assertThatThrownBy(() -> client(server).results(preparedResultsRequest()))
                .isInstanceOf(SearchEngineRequestException.class)
                .extracting("errorCode", "machineCode", "retryAfterSeconds")
                .containsExactly(
                    wcwdfu.weasel.search.domain.ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE,
                    "IDEMPOTENCY_STORE_UNAVAILABLE",
                    0L
                );
            assertThat(attempts).hasValue(3);
        }
    }

    @Test
    void progressiveRequestShouldMapInvalidIdempotencyKeyWithoutRetry() throws IOException {
        AtomicInteger attempts = new AtomicInteger();
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange -> {
            attempts.incrementAndGet();
            respond(exchange, 400, """
                {"status":"error","error":{"code":"INVALID_IDEMPOTENCY_KEY","message":"invalid"}}
                """);
        })) {
            assertThatThrownBy(() -> client(server).results(preparedResultsRequest()))
                .isInstanceOf(SearchEngineRequestException.class)
                .extracting("errorCode", "machineCode")
                .containsExactly(
                    wcwdfu.weasel.search.domain.ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR,
                    "INVALID_IDEMPOTENCY_KEY"
                );
            assertThat(attempts).hasValue(1);
        }
    }

    @Test
    void progressiveRequestShouldMapExhaustedInProgressRetriesToTimeout() throws IOException {
        AtomicInteger attempts = new AtomicInteger();
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange -> {
            attempts.incrementAndGet();
            exchange.getResponseHeaders().set("Retry-After", "0");
            respond(exchange, 409, """
                {"status":"error","error":{"code":"REQUEST_IN_PROGRESS","message":"running"}}
                """);
        })) {
            assertThatThrownBy(() -> client(server).results(preparedResultsRequest()))
                .isInstanceOf(SearchEngineRequestException.class)
                .extracting("errorCode", "machineCode")
                .containsExactly(
                    wcwdfu.weasel.search.domain.ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT,
                    "REQUEST_IN_PROGRESS"
                );
            assertThat(attempts).hasValue(3);
        }
    }

    @Test
    void resourceAccessTimeoutShouldUseTheTimeoutPublicCode() {
        SearchEngineRequestException exception = SearchEngineRequestException.fromTransport(
            new ResourceAccessException("timed out", new SocketTimeoutException("read timed out"))
        ).orElseThrow();

        assertThat(exception.errorCode()).isEqualTo("SEARCH_ENGINE_TIMEOUT");
    }

    @Test
    void resourceAccessConnectTimeoutShouldUseTheUnavailablePublicCode() {
        SearchEngineRequestException exception = SearchEngineRequestException.fromTransport(
            new ResourceAccessException("timed out", new SocketTimeoutException("Connect timed out"))
        ).orElseThrow();

        assertThat(exception.errorCode()).isEqualTo("SEARCH_ENGINE_UNAVAILABLE");
    }

    @Test
    void inputPatternShouldMapConnectionRefusedToSearchEngineUnavailable() throws IOException {
        int port = unusedLoopbackPort();
        SearchEngineClient client = client("http://127.0.0.1:" + port, 1, 1);

        assertThatThrownBy(() -> client.inputPattern(
            SearchEngineSearchRequest.from(request()),
            "chart.png",
            imageContent()
        ))
            .isInstanceOf(SearchEngineRequestException.class)
            .hasMessage("Search engine is unavailable.")
            .extracting("errorCode")
            .isEqualTo(ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE);
    }

    @Test
    void searchShouldMapDelayedResponseBodyToSearchEngineTimeout() throws IOException {
        try (TestSearchEngineServer server = TestSearchEngineServer.start(exchange -> {
            exchange.getRequestBody().readAllBytes();
            respondAfterDelay(exchange, 200, "{}", 3_000);
        })) {
            SearchEngineClient client = client(server.baseUrl(), 1, 1);

            assertThatThrownBy(() -> client.search(request(), imageContent()))
                .isInstanceOf(SearchEngineRequestException.class)
                .hasMessage("Search engine request timed out.")
                .extracting("errorCode")
                .isEqualTo(ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT);
        }
    }

    private SearchEngineClient client(TestSearchEngineServer server) {
        return client(server.baseUrl(), 5, 5);
    }

    private SearchEngineClient client(String baseUrl, long connectTimeoutSeconds, long readTimeoutSeconds) {
        return new SearchEngineClient(
            new SearchEngineProperties(baseUrl, connectTimeoutSeconds, readTimeoutSeconds),
            JsonMapper.builder()
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build(),
            ObservationRegistry.NOOP
        );
    }

    private int unusedLoopbackPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            return socket.getLocalPort();
        }
    }

    private SearchEngineResultsRequest preparedResultsRequest() {
        return new SearchEngineResultsRequest(
            "100",
            AccountTier.PAID,
            new ChartSearchInputPattern(
                null,
                null,
                "BTCUSDT",
                null,
                null,
                null,
                "cash",
                null,
                null,
                null,
                null,
                null,
                sourceChart()
            ),
            searchContext(),
            new ChartSearchEffectiveOptions(
                "fixed_window",
                48,
                "l2",
                20,
                new ChartSearchEffectiveOptions.Filters(
                    List.of(),
                    "ANY_TIMEFRAME",
                    "ANY_SYMBOL",
                    "ANY_ASSET_CLASS",
                    "ANY",
                    "ANY",
                    null,
                    null,
                    List.of(),
                    null,
                    null,
                    null,
                    null
                ),
                new ChartSearchEffectiveOptions.RerankWeights(0.3, 0.3, 0.2, 0.15, 0.05)
            )
        );
    }

    private ChartSearchSourceChart sourceChart() {
        return new ChartSearchSourceChart(
            "image",
            "stock",
            "온코닉테라퓨틱스",
            null,
            "KRX",
            "1d",
            new ChartSearchSourceDateRange(
                Instant.parse("2025-08-06T15:00:00Z"),
                Instant.parse("2026-08-05T15:00:00Z")
            ),
            "common_stock",
            "cash",
            "candlestick",
            0.9,
            List.of("25/08/07", "08/06"),
            true
        );
    }

    private Map<String, Object> searchContext() {
        Map<String, Object> sourceChart = new LinkedHashMap<>();
        sourceChart.put("sourceType", "image");
        sourceChart.put("assetClass", "stock");
        sourceChart.put("instrumentName", "온코닉테라퓨틱스");
        sourceChart.put("symbol", null);
        sourceChart.put("exchange", "KRX");
        sourceChart.put("interval", "1d");
        sourceChart.put("dateRange", Map.of(
            "start_time", "2025-08-07T00:00:00+09:00",
            "end_time", "2026-08-06T00:00:00+09:00"
        ));
        sourceChart.put("instrumentType", "common_stock");
        sourceChart.put("productForm", "cash");
        sourceChart.put("chartType", "candlestick");
        sourceChart.put("confidence", 0.9);
        sourceChart.put("visibleTimeTicks", List.of("25/08/07", "08/06"));
        sourceChart.put("dateRangeIsInferred", true);

        Map<String, Object> searchContext = new LinkedHashMap<>();
        searchContext.put("featureVersion", "chart-window-v1");
        searchContext.put("sourceChart", sourceChart);
        return searchContext;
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
            user, AccountTier.FREE,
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

    private static void respondAfterDelay(
        HttpExchange exchange,
        int statusCode,
        String body,
        long delayMillis
    ) throws IOException {
        byte[] response = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().put("Content-Type", List.of("application/json"));
        exchange.sendResponseHeaders(statusCode, response.length);
        delay(delayMillis);
        exchange.getResponseBody().write(response);
        exchange.close();
    }

    private static void delay(long millis) throws IOException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("Test server delay was interrupted.", exception);
        }
    }

    private record CapturedRequest(
        String path,
        String contentType,
        String idempotencyKey,
        String body
    ) {

        static CapturedRequest from(HttpExchange exchange) throws IOException {
            return new CapturedRequest(
                exchange.getRequestURI().getPath(),
                exchange.getRequestHeaders().getFirst("Content-Type"),
                exchange.getRequestHeaders().getFirst("Idempotency-Key"),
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
