package wcwdfu.weasel.search.infra;

import static org.assertj.core.api.Assertions.assertThat;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.chat.domain.ChatAttachment;
import wcwdfu.weasel.chat.domain.ChatAttachmentType;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.search.domain.ChartSearchAssetScope;
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope;
import wcwdfu.weasel.search.domain.ChartSearchMode;
import wcwdfu.weasel.search.domain.ChartSearchProductFormScope;
import wcwdfu.weasel.search.domain.ChartSearchRequest;
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode;
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.AccountTier;

class SearchEngineSearchRequestTest {

    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder()
        .findAndAddModules()
        .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
        .build();

    @Test
    void guestV2DelegatesDefaultWeightsAndKeepsGuestFilters() throws Exception {
        var request = SearchEngineSearchRequest.forGuest("guest-v2", "v2");
        JsonNode json = OBJECT_MAPPER.readTree(OBJECT_MAPPER.writeValueAsString(request));

        assertThat(request.searchPipelineVersion()).isEqualTo("v2");
        assertThat(request.searchOptions().rerankWeights()).isNull();
        assertThat(json.path("search_options").has("rerank_weights")).isFalse();
        assertThat(request.searchOptions().topK()).isEqualTo(20);
        assertThat(request.searchOptions().filters().timeframeMode()).isEqualTo("EXACT_TIMEFRAME");
        assertThat(request.accountTier()).isEqualTo(AccountTier.FREE);
        assertThat(request.threadId()).isNull();
    }

    @Test
    void guestV1KeepsExistingDefaultWeights() {
        var request = SearchEngineSearchRequest.forGuest("guest-v1", "v1");

        assertThat(request.searchOptions().rerankWeights())
            .isEqualTo(new wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions.RerankWeights(
                0.3, 0.3, 0.2, 0.15, 0.05));
    }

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
        assertThat(json.path("account_tier").asText()).isEqualTo("FREE");
        assertThat(json.path("search_pipeline_version").asText()).isEqualTo("v1");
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
        assertThat(json.path("search_options").path("filters").path("product_form_scope").asText())
            .isEqualTo("ANY");
        assertThat(json.has("sourceChart")).isFalse();
        assertThat(json.has("searchPreferences")).isFalse();
    }

    @Test
    void forwardsSearchScopePreferencesToSearchEngineFilters() throws Exception {
        ChartSearchRequest request = request(Map.of());
        ReflectionTestUtils.setField(request, "timeframeMode", ChartSearchTimeframeMode.EXACT_TIMEFRAME);
        ReflectionTestUtils.setField(request, "symbolMode", ChartSearchSymbolMode.SAME_SYMBOL_ONLY);
        ReflectionTestUtils.setField(request, "assetScope", ChartSearchAssetScope.SAME_ASSET_CLASS);
        ReflectionTestUtils.setField(request, "instrumentTypeScope", ChartSearchInstrumentTypeScope.SAME_INSTRUMENT_TYPE);
        ReflectionTestUtils.setField(request, "productFormScope", ChartSearchProductFormScope.SAME_PRODUCT_FORM);

        JsonNode filters = OBJECT_MAPPER
            .readTree(OBJECT_MAPPER.writeValueAsString(SearchEngineSearchRequest.from(request)))
            .path("search_options")
            .path("filters");

        assertThat(filters.path("timeframe_mode").asText()).isEqualTo("EXACT_TIMEFRAME");
        assertThat(filters.path("symbol_mode").asText()).isEqualTo("SAME_SYMBOL_ONLY");
        assertThat(filters.path("asset_scope").asText()).isEqualTo("SAME_ASSET_CLASS");
        assertThat(filters.path("instrument_type_scope").asText()).isEqualTo("SAME_INSTRUMENT_TYPE");
        assertThat(filters.path("product_form_scope").asText()).isEqualTo("SAME_PRODUCT_FORM");
    }

    @Test
    void keepsAssetInstrumentAndProductFormScopesIndependent() throws Exception {
        ChartSearchRequest sameCashProduct = request(Map.of());
        ReflectionTestUtils.setField(
            sameCashProduct,
            "productFormScope",
            ChartSearchProductFormScope.SAME_PRODUCT_FORM
        );
        JsonNode cashFilters = filters(sameCashProduct);
        assertThat(cashFilters.path("asset_scope").asText()).isEqualTo("ANY_ASSET_CLASS");
        assertThat(cashFilters.path("instrument_type_scope").asText()).isEqualTo("ANY");
        assertThat(cashFilters.path("product_form_scope").asText()).isEqualTo("SAME_PRODUCT_FORM");

        ChartSearchRequest sameAsset = request(Map.of());
        ReflectionTestUtils.setField(sameAsset, "assetScope", ChartSearchAssetScope.SAME_ASSET_CLASS);
        JsonNode assetFilters = filters(sameAsset);
        assertThat(assetFilters.path("asset_scope").asText()).isEqualTo("SAME_ASSET_CLASS");
        assertThat(assetFilters.path("instrument_type_scope").asText()).isEqualTo("ANY");
        assertThat(assetFilters.path("product_form_scope").asText()).isEqualTo("ANY");

        ChartSearchRequest sameInstrument = request(Map.of());
        ReflectionTestUtils.setField(
            sameInstrument,
            "instrumentTypeScope",
            ChartSearchInstrumentTypeScope.SAME_INSTRUMENT_TYPE
        );
        JsonNode instrumentFilters = filters(sameInstrument);
        assertThat(instrumentFilters.path("asset_scope").asText()).isEqualTo("ANY_ASSET_CLASS");
        assertThat(instrumentFilters.path("instrument_type_scope").asText())
            .isEqualTo("SAME_INSTRUMENT_TYPE");
        assertThat(instrumentFilters.path("product_form_scope").asText()).isEqualTo("ANY");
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

    @Test
    void forwardsKnownSourceChartWhenSpringAlreadyHasIt() throws Exception {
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
        sourceChart.put("visibleTimeTicks", java.util.List.of("25/08/07", "08/06"));
        sourceChart.put("dateRangeIsInferred", true);

        JsonNode json = OBJECT_MAPPER.readTree(OBJECT_MAPPER.writeValueAsString(
            SearchEngineSearchRequest.from(request(Map.of("sourceChart", sourceChart)))
        ));

        JsonNode serializedSourceChart = json.path("sourceChart");
        assertThat(serializedSourceChart.path("sourceType").asText()).isEqualTo("image");
        assertThat(serializedSourceChart.path("assetClass").asText()).isEqualTo("equity");
        assertThat(serializedSourceChart.path("instrumentName").asText()).isEqualTo("온코닉테라퓨틱스");
        assertThat(serializedSourceChart.path("symbol").isNull()).isTrue();
        assertThat(serializedSourceChart.path("exchange").asText()).isEqualTo("KRX");
        assertThat(serializedSourceChart.path("productForm").asText()).isEqualTo("cash");
        assertThat(serializedSourceChart.path("dateRange").path("start_time").asText())
            .isEqualTo("2025-08-06T15:00:00Z");
        assertThat(serializedSourceChart.path("dateRangeIsInferred").asBoolean()).isTrue();
    }

    private JsonNode filters(ChartSearchRequest request) throws Exception {
        return OBJECT_MAPPER
            .readTree(OBJECT_MAPPER.writeValueAsString(SearchEngineSearchRequest.from(request)))
            .path("search_options")
            .path("filters");
    }

    @ParameterizedTest
    @EnumSource(AccountTier.class)
    void bothStagesSerializeStoredTierRegardlessOfSettingsOrEngineContext(AccountTier tier) {
        AccountTier forgedTier = tier == AccountTier.FREE ? AccountTier.PAID : AccountTier.FREE;
        ChartSearchRequest request = request(Map.of("account_tier", forgedTier.name()), tier);
        request.attachSearchContext(Map.of("account_tier", forgedTier.name()));

        JsonNode input = OBJECT_MAPPER.valueToTree(SearchEngineSearchRequest.from(request));
        JsonNode results = OBJECT_MAPPER.valueToTree(SearchEngineResultsRequest.from(request));

        assertThat(input.path("account_tier").asText()).isEqualTo(tier.name());
        assertThat(results.path("account_tier").asText()).isEqualTo(tier.name());
        assertThat(input.has("accountTier")).isFalse();
        assertThat(results.has("accountTier")).isFalse();
    }

    @Test
    void arbitraryEngineIdIsForwardedWithoutMainServerEnginePolicy() {
        ChartSearchRequest request = request(Map.of(
            "search_options",
            Map.of("window_size", 96)
        ));
        ReflectionTestUtils.setField(request, "searchEngineId", "candidate");

        SearchEngineSearchRequest input = SearchEngineSearchRequest.from(request);
        SearchEngineResultsRequest results = SearchEngineResultsRequest.from(request);

        assertThat(input.searchPipelineVersion()).isEqualTo("candidate");
        assertThat(results.searchPipelineVersion()).isEqualTo("candidate");
        assertThat(input.searchOptions().windowSize()).isEqualTo(96);
        assertThat(input.searchOptions().rerankWeights())
            .isEqualTo(new wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions.RerankWeights(
                0.3,
                0.3,
                0.2,
                0.15,
                0.05
            ));
    }

    @Test
    void v2OmitsUnspecifiedWeightsSoTheEngineOwnsDefaults() {
        for (Map<String, Object> settings : java.util.List.of(Map.<String, Object>of(),
            Map.<String, Object>of("search_options", Map.of("rerank_weights", Map.of())))) {
            ChartSearchRequest request = request(settings);
            ReflectionTestUtils.setField(request, "searchEngineId", "v2");
            JsonNode json = OBJECT_MAPPER.valueToTree(SearchEngineSearchRequest.from(request));
            assertThat(json.path("search_pipeline_version").asText()).isEqualTo("v2");
            assertThat(json.path("search_options").has("rerank_weights")).isFalse();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"rerank_weights", "rerankWeights"})
    void v2SendsOnlyExplicitWeightsIncludingZeroForBothNamingStyles(String weightsKey) {
        boolean snakeCase = weightsKey.equals("rerank_weights");
        ChartSearchRequest request = request(Map.of("search_options", Map.of(weightsKey,
            Map.of(snakeCase ? "price_shape" : "priceShape", 0.0,
                snakeCase ? "volume_pattern" : "volumePattern", 0.4))));
        ReflectionTestUtils.setField(request, "searchEngineId", "v2");

        JsonNode weights = OBJECT_MAPPER.valueToTree(SearchEngineSearchRequest.from(request))
            .path("search_options").path("rerank_weights");

        assertThat(weights.size()).isEqualTo(2);
        assertThat(weights.path("price_shape").asDouble()).isZero();
        assertThat(weights.path("volume_pattern").asDouble()).isEqualTo(0.4);
        assertThat(weights.has("candle_shape")).isFalse();
        assertThat(weights.has("wick")).isFalse();
        assertThat(weights.has("volatility")).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"v1", "v2"})
    void preservesEveryExplicitWeightIncludingZero(String engineId) {
        ChartSearchRequest request = request(Map.of("search_options", Map.of("rerank_weights",
            Map.of("price_shape", 0.0, "candle_shape", 0.2, "wick", 0.3,
                "volume_pattern", 0.4, "volatility", 0.1))));
        ReflectionTestUtils.setField(request, "searchEngineId", engineId);
        var weights = SearchEngineSearchRequest.from(request).searchOptions().rerankWeights();
        assertThat(weights).isEqualTo(new wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions.RerankWeights(
            0.0, 0.2, 0.3, 0.4, 0.1));
    }

    @Test
    void v1KeepsLegacyDefaultsForMissingAndPartialWeights() {
        var defaults = new wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions.RerankWeights(
            0.3, 0.3, 0.2, 0.15, 0.05);
        assertThat(SearchEngineSearchRequest.from(request(Map.of())).searchOptions().rerankWeights()).isEqualTo(defaults);
        ChartSearchRequest partial = request(Map.of("search_options",
            Map.of("rerank_weights", Map.of("price_shape", 0.0))));
        assertThat(SearchEngineSearchRequest.from(partial).searchOptions().rerankWeights())
            .isEqualTo(new wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions.RerankWeights(
                0.0, 0.3, 0.2, 0.15, 0.05));
    }

    @Test
    void resultsReuseEffectiveWeightsAndHashInsteadOfResolvingDefaultsAgain() {
        ChartSearchRequest request = request(Map.of());
        ReflectionTestUtils.setField(request, "searchEngineId", "v2");
        var initial = SearchEngineSearchRequest.from(request).searchOptions();
        assertThat(initial.rerankWeights()).isNull();
        var effective = new wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions(
            initial.searchProfile(), 48, initial.distanceMetric(), initial.topK(), initial.filters(),
            new wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions.RerankWeights(0.50, 0.07, 0.07, 0.30, 0.06));
        request.attachEffectiveSearchOptions(effective, "engine-effective-hash");
        request.attachSearchContext(Map.of("effectiveSearchOptionsHash", "engine-effective-hash"));

        var results = SearchEngineResultsRequest.from(request);
        assertThat(results.searchOptions()).isSameAs(effective);
        assertThat(results.searchContext()).containsEntry("effectiveSearchOptionsHash", request.getEffectiveSearchOptionsHash());
        JsonNode weights = OBJECT_MAPPER.valueToTree(results).path("search_options").path("rerank_weights");
        assertThat(weights.size()).isEqualTo(5);
        assertThat(weights.path("price_shape").asDouble()).isEqualTo(0.50);
        assertThat(weights.path("volume_pattern").asDouble()).isEqualTo(0.30);
        assertThat(weights.path("candle_shape").asDouble()).isEqualTo(0.07);
        assertThat(weights.path("wick").asDouble()).isEqualTo(0.07);
        assertThat(weights.path("volatility").asDouble()).isEqualTo(0.06);
    }

    private ChartSearchRequest request(Map<String, Object> searchSettingsJson) {
        return request(searchSettingsJson, AccountTier.FREE);
    }

    private ChartSearchRequest request(Map<String, Object> searchSettingsJson, AccountTier tier) {
        UserAccount user = user();
        ChatThread thread = thread(user);
        ChatMessage userMessage = message(thread, user);
        ChatAttachment attachment = attachment(userMessage);
        ChartSearchRequest request = new ChartSearchRequest(
            user,
            tier,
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
