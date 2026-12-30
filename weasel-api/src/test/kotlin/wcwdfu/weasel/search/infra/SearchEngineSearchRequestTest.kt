package wcwdfu.weasel.search.infra

import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatAttachmentType
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatMessageRole
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.search.domain.ChartSearchAssetScope
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope
import wcwdfu.weasel.search.domain.ChartSearchMode
import wcwdfu.weasel.search.domain.ChartSearchProductFormScope
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.test.util.ReflectionTestUtils
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.cfg.DateTimeFeature
import tools.jackson.databind.json.JsonMapper
import wcwdfu.weasel.chat.domain.*
import wcwdfu.weasel.search.domain.*
import wcwdfu.weasel.user.account.domain.AccountTier
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

class SearchEngineSearchRequestTest {
    @Test
    fun partialSourceChartKeepsKnownFieldsAndLeavesEngineDefaultsUnset() {
        val source = mapOf("symbol" to "MAGMAUSDT", "interval" to "1d", "exchange" to "  ")
        val payload = SearchEngineSearchRequest.from(request(mutableMapOf("sourceChart" to source)))
        val json = OBJECT_MAPPER.valueToTree<JsonNode>(payload)
        val chart = json.path("sourceChart")

        Assertions.assertThat(chart.path("symbol").asString()).isEqualTo("MAGMAUSDT")
        Assertions.assertThat(chart.path("interval").asString()).isEqualTo("1d")
        Assertions.assertThat(chart.path("exchange").isNull).isTrue()
        Assertions.assertThat(chart.propertyNames())
            .doesNotContain("sourceType", "assetClass", "visibleTimeTicks", "dateRangeIsInferred")
        Assertions.assertThat(json.at("/search_options/filters/market_types").toString()).isEqualTo("[]")
    }

    @Test
    fun keepsKnownSourceIdentitySeparateFromCandidateMarketFilter() {
        val source = mapOf("symbol" to "MAGMAUSDT", "exchange" to "BINANCE", "instrumentType" to "perpetual_future")
        val request = request(mutableMapOf("sourceChart" to source))
        ReflectionTestUtils.setField(request, "marketScope", ChartSearchMarketScope.SPOT_ONLY)
        val payload = SearchEngineSearchRequest.from(request)

        Assertions.assertThat(payload.sourceChart!!.symbol).isEqualTo("MAGMAUSDT")
        Assertions.assertThat(payload.sourceChart.exchange).isEqualTo("BINANCE")
        Assertions.assertThat(payload.sourceChart.instrumentType).isEqualTo("perpetual_future")
        Assertions.assertThat(payload.searchOptions!!.filters!!.marketTypes).containsExactly("SPOT")
    }

    @Test
    fun excludesBlankAndNonStringSymbolsBeforeSendingSearchRequest() {
        val settings = mutableMapOf<String, Any?>(
            "search_options" to mutableMapOf<String, Any?>(
                "filters" to mutableMapOf<String, Any?>(
                    "exclude_symbols" to mutableListOf(null, "", "  ", " btcusdt ", 123, "ethusdt")
                )
            )
        )

        val payload = SearchEngineSearchRequest.from(request(settings))

        Assertions.assertThat(payload.searchOptions!!.filters!!.excludeSymbols)
            .containsExactly("BTCUSDT", "ETHUSDT")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun guestV2DelegatesDefaultWeightsAndKeepsGuestFilters() {
        val request = SearchEngineSearchRequest.forGuest("guest-v2", "v2")
        val json: JsonNode = OBJECT_MAPPER.readTree(OBJECT_MAPPER.writeValueAsString(request))

        Assertions.assertThat(request.searchPipelineVersion).isEqualTo("v2")
        Assertions.assertThat<ChartSearchEffectiveOptions.RerankWeights?>(request.searchOptions!!.rerankWeights).isNull()
        Assertions.assertThat(json.path("search_options").has("rerank_weights")).isFalse()
        Assertions.assertThat(request.searchOptions.topK).isEqualTo(20)
        Assertions.assertThat(request.searchOptions.filters!!.timeframeMode).isEqualTo("EXACT_TIMEFRAME")
        Assertions.assertThat<AccountTier?>(request.accountTier).isEqualTo(AccountTier.FREE)
        Assertions.assertThat(request.threadId).isNull()
    }

    @Test
    fun guestV1KeepsExistingDefaultWeights() {
        val request = SearchEngineSearchRequest.forGuest("guest-v1", "v1")

        Assertions.assertThat<ChartSearchEffectiveOptions.RerankWeights?>(request.searchOptions!!.rerankWeights)
            .isEqualTo(
                ChartSearchEffectiveOptions.RerankWeights(
                    0.3, 0.3, 0.2, 0.15, 0.05
                )
            )
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun serializesAnalysisSearchRequestContract() {
        val request = request(
            java.util.Map.of<String, Any?>(
                "search_options",
                java.util.Map.of(
                    "window_size", 96,
                    "distance_metric", "l2",
                    "top_k", 30
                )
            )
        )

        val json: JsonNode =
            OBJECT_MAPPER.readTree(OBJECT_MAPPER.writeValueAsString(SearchEngineSearchRequest.from(request)))

        Assertions.assertThat(json.path("request_id").asText()).isEqualTo("100")
        Assertions.assertThat(json.path("account_tier").asText()).isEqualTo("FREE")
        Assertions.assertThat(json.path("search_pipeline_version").asText()).isEqualTo("v1")
        Assertions.assertThat(json.path("thread_id").asText()).isEqualTo("10")
        Assertions.assertThat(json.path("user_message_id").asText()).isEqualTo("20")
        Assertions.assertThat(json.path("image_ref").asText()).isEqualTo("30")
        Assertions.assertThat(json.path("prompt_text").asText()).isEqualTo("find similar setup")
        Assertions.assertThat(json.path("search_options").path("search_profile").asText()).isEqualTo("fixed_window")
        Assertions.assertThat(json.path("search_options").path("window_size").asInt()).isEqualTo(96)
        Assertions.assertThat(json.path("search_options").path("distance_metric").asText()).isEqualTo("l2")
        Assertions.assertThat(json.path("search_options").path("top_k").asInt()).isEqualTo(30)
        Assertions.assertThat(json.path("search_options").path("filters").path("market_types").isArray()).isTrue()
        Assertions.assertThat(json.path("search_options").path("filters").path("timeframe_mode").asText())
            .isEqualTo("ANY_TIMEFRAME")
        Assertions.assertThat(json.path("search_options").path("filters").path("symbol_mode").asText())
            .isEqualTo("ANY_SYMBOL")
        Assertions.assertThat(json.path("search_options").path("filters").path("asset_scope").asText())
            .isEqualTo("ANY_ASSET_CLASS")
        Assertions.assertThat(json.path("search_options").path("filters").path("instrument_type_scope").asText())
            .isEqualTo("ANY")
        Assertions.assertThat(json.path("search_options").path("filters").path("product_form_scope").asText())
            .isEqualTo("ANY")
        Assertions.assertThat(json.has("sourceChart")).isFalse()
        Assertions.assertThat(json.has("searchPreferences")).isFalse()
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun forwardsSearchScopePreferencesToSearchEngineFilters() {
        val request = request(java.util.Map.of<String, Any?>())
        ReflectionTestUtils.setField(request, "timeframeMode", ChartSearchTimeframeMode.EXACT_TIMEFRAME)
        ReflectionTestUtils.setField(request, "symbolMode", ChartSearchSymbolMode.SAME_SYMBOL_ONLY)
        ReflectionTestUtils.setField(request, "assetScope", ChartSearchAssetScope.SAME_ASSET_CLASS)
        ReflectionTestUtils.setField(
            request,
            "instrumentTypeScope",
            ChartSearchInstrumentTypeScope.SAME_INSTRUMENT_TYPE
        )
        ReflectionTestUtils.setField(request, "productFormScope", ChartSearchProductFormScope.SAME_PRODUCT_FORM)

        val filters: JsonNode = OBJECT_MAPPER
            .readTree(OBJECT_MAPPER.writeValueAsString(SearchEngineSearchRequest.from(request)))
            .path("search_options")
            .path("filters")

        Assertions.assertThat(filters.path("timeframe_mode").asText()).isEqualTo("EXACT_TIMEFRAME")
        Assertions.assertThat(filters.path("symbol_mode").asText()).isEqualTo("SAME_SYMBOL_ONLY")
        Assertions.assertThat(filters.path("asset_scope").asText()).isEqualTo("SAME_ASSET_CLASS")
        Assertions.assertThat(filters.path("instrument_type_scope").asText()).isEqualTo("SAME_INSTRUMENT_TYPE")
        Assertions.assertThat(filters.path("product_form_scope").asText()).isEqualTo("SAME_PRODUCT_FORM")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun keepsAssetInstrumentAndProductFormScopesIndependent() {
        val sameCashProduct = request(java.util.Map.of<String, Any?>())
        ReflectionTestUtils.setField(
            sameCashProduct,
            "productFormScope",
            ChartSearchProductFormScope.SAME_PRODUCT_FORM
        )
        val cashFilters = filters(sameCashProduct)
        Assertions.assertThat(cashFilters.path("asset_scope").asText()).isEqualTo("ANY_ASSET_CLASS")
        Assertions.assertThat(cashFilters.path("instrument_type_scope").asText()).isEqualTo("ANY")
        Assertions.assertThat(cashFilters.path("product_form_scope").asText()).isEqualTo("SAME_PRODUCT_FORM")

        val sameAsset = request(java.util.Map.of<String, Any?>())
        ReflectionTestUtils.setField(sameAsset, "assetScope", ChartSearchAssetScope.SAME_ASSET_CLASS)
        val assetFilters = filters(sameAsset)
        Assertions.assertThat(assetFilters.path("asset_scope").asText()).isEqualTo("SAME_ASSET_CLASS")
        Assertions.assertThat(assetFilters.path("instrument_type_scope").asText()).isEqualTo("ANY")
        Assertions.assertThat(assetFilters.path("product_form_scope").asText()).isEqualTo("ANY")

        val sameInstrument = request(java.util.Map.of<String, Any?>())
        ReflectionTestUtils.setField(
            sameInstrument,
            "instrumentTypeScope",
            ChartSearchInstrumentTypeScope.SAME_INSTRUMENT_TYPE
        )
        val instrumentFilters = filters(sameInstrument)
        Assertions.assertThat(instrumentFilters.path("asset_scope").asText()).isEqualTo("ANY_ASSET_CLASS")
        Assertions.assertThat(instrumentFilters.path("instrument_type_scope").asText())
            .isEqualTo("SAME_INSTRUMENT_TYPE")
        Assertions.assertThat(instrumentFilters.path("product_form_scope").asText()).isEqualTo("ANY")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun omitsWindowSizeWhenItWasNotExplicitlyProvided() {
        val request = request(java.util.Map.of<String, Any?>())

        val searchOptions: JsonNode = OBJECT_MAPPER
            .readTree(OBJECT_MAPPER.writeValueAsString(SearchEngineSearchRequest.from(request)))
            .path("search_options")

        Assertions.assertThat(searchOptions.has("window_size")).isFalse()
        Assertions.assertThat(searchOptions.path("search_profile").asText()).isEqualTo("fixed_window")
        Assertions.assertThat(searchOptions.path("top_k").asInt()).isEqualTo(20)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun forwardsKnownSourceChartWhenSpringAlreadyHasIt() {
        val sourceChart: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        sourceChart.put("sourceType", "image")
        sourceChart.put("assetClass", "stock")
        sourceChart.put("instrumentName", "온코닉테라퓨틱스")
        sourceChart.put("symbol", null)
        sourceChart.put("exchange", "KRX")
        sourceChart.put("interval", "1d")
        sourceChart.put(
            "dateRange", java.util.Map.of<String, String>(
                "start_time", "2025-08-07T00:00:00+09:00",
                "end_time", "2026-08-06T00:00:00+09:00"
            )
        )
        sourceChart.put("instrumentType", "common_stock")
        sourceChart.put("productForm", "cash")
        sourceChart.put("chartType", "candlestick")
        sourceChart.put("confidence", 0.9)
        sourceChart.put("visibleTimeTicks", mutableListOf<String>("25/08/07", "08/06"))
        sourceChart.put("dateRangeIsInferred", true)

        val json: JsonNode = OBJECT_MAPPER.readTree(
            OBJECT_MAPPER.writeValueAsString(
                SearchEngineSearchRequest.from(request(java.util.Map.of<String, Any?>("sourceChart", sourceChart)))
            )
        )

        val serializedSourceChart = json.path("sourceChart")
        Assertions.assertThat(serializedSourceChart.path("sourceType").asText()).isEqualTo("image")
        Assertions.assertThat(serializedSourceChart.path("assetClass").asText()).isEqualTo("equity")
        Assertions.assertThat(serializedSourceChart.path("instrumentName").asText()).isEqualTo("온코닉테라퓨틱스")
        Assertions.assertThat(serializedSourceChart.path("symbol").isNull()).isTrue()
        Assertions.assertThat(serializedSourceChart.path("exchange").asText()).isEqualTo("KRX")
        Assertions.assertThat(serializedSourceChart.path("productForm").asText()).isEqualTo("cash")
        Assertions.assertThat(serializedSourceChart.path("dateRange").path("start_time").asText())
            .isEqualTo("2025-08-06T15:00:00Z")
        Assertions.assertThat(serializedSourceChart.path("dateRangeIsInferred").asBoolean()).isTrue()
    }

    @kotlin.Throws(Exception::class)
    private fun filters(request: ChartSearchRequest?): JsonNode {
        return OBJECT_MAPPER
            .readTree(OBJECT_MAPPER.writeValueAsString(SearchEngineSearchRequest.from(request!!)))
            .path("search_options")
            .path("filters")
    }

    @ParameterizedTest
    @EnumSource(AccountTier::class)
    fun bothStagesSerializeStoredTierRegardlessOfSettingsOrEngineContext(tier: AccountTier) {
        val forgedTier = if (tier == AccountTier.FREE) AccountTier.PAID else AccountTier.FREE
        val request = request(java.util.Map.of<String, Any?>("account_tier", forgedTier.name), tier)
        request.attachSearchContext(java.util.Map.of<String, Any?>("account_tier", forgedTier.name))

        val input: JsonNode = OBJECT_MAPPER.valueToTree<JsonNode?>(SearchEngineSearchRequest.from(request))
        val results: JsonNode = OBJECT_MAPPER.valueToTree<JsonNode?>(SearchEngineResultsRequest.from(request))

        Assertions.assertThat(input.path("account_tier").asText()).isEqualTo(tier.name)
        Assertions.assertThat(results.path("account_tier").asText()).isEqualTo(tier.name)
        Assertions.assertThat(input.has("accountTier")).isFalse()
        Assertions.assertThat(results.has("accountTier")).isFalse()
    }

    @Test
    fun arbitraryEngineIdIsForwardedWithoutMainServerEnginePolicy() {
        val request = request(
            java.util.Map.of<String, Any?>(
                "search_options",
                java.util.Map.of<String, Int>("window_size", 96)
            )
        )
        ReflectionTestUtils.setField(request, "searchEngineId", "candidate")

        val input = SearchEngineSearchRequest.from(request)
        val results = SearchEngineResultsRequest.from(request)

        Assertions.assertThat(input.searchPipelineVersion).isEqualTo("candidate")
        Assertions.assertThat(results.searchPipelineVersion).isEqualTo("candidate")
        Assertions.assertThat(input.searchOptions!!.windowSize).isEqualTo(96)
        Assertions.assertThat<ChartSearchEffectiveOptions.RerankWeights?>(input.searchOptions.rerankWeights)
            .isEqualTo(
                ChartSearchEffectiveOptions.RerankWeights(
                    0.3,
                    0.3,
                    0.2,
                    0.15,
                    0.05
                )
            )
    }

    @Test
    fun v2OmitsUnspecifiedWeightsSoTheEngineOwnsDefaults() {
        for (settings in java.util.List.of<MutableMap<String, Any?>?>(
            java.util.Map.of<String, Any?>(),
            java.util.Map.of<String, Any?>(
                "search_options",
                java.util.Map.of<String?, MutableMap<Any?, Any?>?>("rerank_weights", java.util.Map.of<Any?, Any?>())
            )
        )) {
            val request = request(settings)
            ReflectionTestUtils.setField(request, "searchEngineId", "v2")
            val json: JsonNode = OBJECT_MAPPER.valueToTree<JsonNode?>(SearchEngineSearchRequest.from(request))
            Assertions.assertThat(json.path("search_pipeline_version").asText()).isEqualTo("v2")
            Assertions.assertThat(json.path("search_options").has("rerank_weights")).isFalse()
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["rerank_weights", "rerankWeights"])
    fun v2SendsOnlyExplicitWeightsIncludingZeroForBothNamingStyles(weightsKey: String) {
        val snakeCase = weightsKey == "rerank_weights"
        val request = request(
            java.util.Map.of<String, Any?>(
                "search_options", java.util.Map.of<String?, MutableMap<String, Double>?>(
                    weightsKey,
                    java.util.Map.of<String, Double>(
                        if (snakeCase) "price_shape" else "priceShape", 0.0,
                        if (snakeCase) "volume_pattern" else "volumePattern", 0.4
                    )
                )
            )
        )
        ReflectionTestUtils.setField(request, "searchEngineId", "v2")

        val weights: JsonNode = OBJECT_MAPPER.valueToTree<JsonNode?>(SearchEngineSearchRequest.from(request))
            .path("search_options").path("rerank_weights")

        Assertions.assertThat(weights.size()).isEqualTo(2)
        Assertions.assertThat(weights.path("price_shape").asDouble()).isZero()
        Assertions.assertThat(weights.path("volume_pattern").asDouble()).isEqualTo(0.4)
        Assertions.assertThat(weights.has("candle_shape")).isFalse()
        Assertions.assertThat(weights.has("wick")).isFalse()
        Assertions.assertThat(weights.has("volatility")).isFalse()
    }

    @ParameterizedTest
    @ValueSource(strings = ["v1", "v2"])
    fun preservesEveryExplicitWeightIncludingZero(engineId: String?) {
        val request = request(
            java.util.Map.of<String, Any?>(
                "search_options", java.util.Map.of<String?, MutableMap<String, Double>?>(
                    "rerank_weights",
                    java.util.Map.of<String, Double>(
                        "price_shape", 0.0, "candle_shape", 0.2, "wick", 0.3,
                        "volume_pattern", 0.4, "volatility", 0.1
                    )
                )
            )
        )
        ReflectionTestUtils.setField(request, "searchEngineId", engineId)
        val weights = SearchEngineSearchRequest.from(request).searchOptions!!.rerankWeights
        Assertions.assertThat<ChartSearchEffectiveOptions.RerankWeights?>(weights).isEqualTo(
            ChartSearchEffectiveOptions.RerankWeights(
                0.0, 0.2, 0.3, 0.4, 0.1
            )
        )
    }

    @Test
    fun v1KeepsLegacyDefaultsForMissingAndPartialWeights() {
        val defaults = ChartSearchEffectiveOptions.RerankWeights(
            0.3, 0.3, 0.2, 0.15, 0.05
        )
        Assertions.assertThat<ChartSearchEffectiveOptions.RerankWeights?>(SearchEngineSearchRequest.from(request(java.util.Map.of<String, Any?>())).searchOptions!!.rerankWeights)
            .isEqualTo(defaults)
        val partial = request(
            java.util.Map.of<String, Any?>(
                "search_options",
                java.util.Map.of<String?, MutableMap<String, Double>?>(
                    "rerank_weights",
                    java.util.Map.of<String, Double>("price_shape", 0.0)
                )
            )
        )
        Assertions.assertThat<ChartSearchEffectiveOptions.RerankWeights?>(SearchEngineSearchRequest.from(partial).searchOptions!!.rerankWeights)
            .isEqualTo(
                ChartSearchEffectiveOptions.RerankWeights(
                    0.0, 0.3, 0.2, 0.15, 0.05
                )
            )
    }

    @Test
    fun resultsReuseEffectiveWeightsAndHashInsteadOfResolvingDefaultsAgain() {
        val request = request(java.util.Map.of<String, Any?>())
        ReflectionTestUtils.setField(request, "searchEngineId", "v2")
        val initial = SearchEngineSearchRequest.from(request).searchOptions
        Assertions.assertThat<ChartSearchEffectiveOptions.RerankWeights?>(initial!!.rerankWeights).isNull()
        val effective = ChartSearchEffectiveOptions(
            initial.searchProfile, 48, initial.distanceMetric, initial.topK, initial.filters,
            ChartSearchEffectiveOptions.RerankWeights(0.50, 0.07, 0.07, 0.30, 0.06)
        )
        request.attachEffectiveSearchOptions(effective, "engine-effective-hash")
        request.attachSearchContext(java.util.Map.of<String, Any?>("effectiveSearchOptionsHash", "engine-effective-hash"))

        val results = SearchEngineResultsRequest.from(request)
        Assertions.assertThat<ChartSearchEffectiveOptions?>(results.searchOptions).isSameAs(effective)
        Assertions.assertThat<String?, Any?>(results.searchContext)
            .containsEntry("effectiveSearchOptionsHash", request.effectiveSearchOptionsHash)
        val weights: JsonNode =
            OBJECT_MAPPER.valueToTree<JsonNode?>(results).path("search_options").path("rerank_weights")
        Assertions.assertThat(weights.size()).isEqualTo(5)
        Assertions.assertThat(weights.path("price_shape").asDouble()).isEqualTo(0.50)
        Assertions.assertThat(weights.path("volume_pattern").asDouble()).isEqualTo(0.30)
        Assertions.assertThat(weights.path("candle_shape").asDouble()).isEqualTo(0.07)
        Assertions.assertThat(weights.path("wick").asDouble()).isEqualTo(0.07)
        Assertions.assertThat(weights.path("volatility").asDouble()).isEqualTo(0.06)
    }

    private fun request(
        searchSettingsJson: MutableMap<String, Any?>?,
        tier: AccountTier? = AccountTier.FREE
    ): ChartSearchRequest {
        val user = user()
        val thread = thread(user)
        val userMessage = message(thread, user)
        val attachment = attachment(userMessage)
        val request = ChartSearchRequest(
            user,
            tier!!,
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
        )
        ReflectionTestUtils.setField(request, "id", 100L)
        return request
    }

    private fun user(): UserAccount {
        val user = UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.parse("2026-06-13T00:00:00Z")
        )
        ReflectionTestUtils.setField(user, "id", 1L)
        return user
    }

    private fun thread(user: UserAccount?): ChatThread {
        val thread = ChatThread(user, "thread")
        ReflectionTestUtils.setField(thread, "id", 10L)
        return thread
    }

    private fun message(thread: ChatThread?, user: UserAccount?): ChatMessage {
        val message = ChatMessage(thread, user, ChatMessageRole.USER, "", null)
        ReflectionTestUtils.setField(message, "id", 20L)
        ReflectionTestUtils.setField(message, "createdAt", Instant.parse("2026-06-13T00:00:00Z"))
        return message
    }

    private fun attachment(message: ChatMessage?): ChatAttachment {
        val attachment = ChatAttachment(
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
        )
        ReflectionTestUtils.setField(attachment, "id", 30L)
        return attachment
    }

    companion object {
        private val OBJECT_MAPPER: ObjectMapper = JsonMapper.builder()
            .findAndAddModules()
            .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build()
    }
}
