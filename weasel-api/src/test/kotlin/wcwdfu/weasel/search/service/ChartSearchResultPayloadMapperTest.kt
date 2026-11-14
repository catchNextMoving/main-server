package wcwdfu.weasel.search.service

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import wcwdfu.weasel.search.domain.ChartSearchInputPattern
import wcwdfu.weasel.search.domain.ChartSearchSourceChart
import wcwdfu.weasel.search.domain.ChartSearchSourceDateRange
import wcwdfu.weasel.search.infra.CandidateListingDto
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse.*
import java.math.BigDecimal
import java.time.Instant

class ChartSearchResultPayloadMapperTest {
    @Test
    fun omitsNullWarningCodesFromResultSet() {
        val response = response().copy(warnings = mutableListOf(
            Warning(null, "Diagnostic without a code"),
            Warning("low_image_quality", "Low image quality")
        ))

        val resultSet = ChartSearchResultPayloadMapper.resultSet(response, 1, null)

        Assertions.assertThat(resultSet["warnings"]).isEqualTo(listOf("low_image_quality"))
    }

    @Test
    fun resultSetUsesFrontendContractInsteadOfSearchEngineWireShape() {
        val response = response()

        val summary = ChartSearchResultPayloadMapper.summary(response, 1)
        val resultSet = ChartSearchResultPayloadMapper.resultSet(response, 1, summary)

        Assertions.assertThat<String?, Any?>(resultSet)
            .containsEntry("status", "ok")
            .containsEntry("searchProfile", "fixed_window")
            .containsEntry("querySource", "image_extracted")
            .containsEntry("resultCount", 1)
            .containsEntry("warnings", mutableListOf<String>("low_image_quality"))
            .containsKey("appliedOptions")
            .doesNotContainKey("searchOptions")

        Assertions.assertThat<String?, Any?>(map(resultSet.get("query")!!))
            .containsEntry("rangeStart", Instant.parse("2026-04-12T00:00:00Z"))
            .containsEntry("windowSize", 48)
            .doesNotContainKey("range_start")

        Assertions.assertThat<String?, Any?>(map(map(resultSet.get("appliedOptions")!!).get("filters")!!))
            .containsEntry("symbolMode", "SAME_SYMBOL_ONLY")
            .containsEntry("assetScope", "SAME_ASSET_CLASS")
            .containsEntry("instrumentTypeScope", "SAME_INSTRUMENT_TYPE")
            .containsEntry("productFormScope", "SAME_PRODUCT_FORM")
            .containsEntry("timeframeMode", "EXACT_TIMEFRAME")

        val result = map(list(resultSet.get("results"))!!.get(0)!!)
        Assertions.assertThat<String?, Any?>(result)
            .containsEntry("startTime", Instant.parse("2025-01-01T00:00:00Z"))
            .containsEntry("similarityScore", 0.87)
            .containsEntry("chartDataRef", "ohlcv:BTCUSDT:1d:2025-01-01T00:00:00Z:2025-02-18T00:00:00Z")
            .containsKey("candidateListing")
            .containsKey("chartTarget")
            .doesNotContainKeys("market", "listingId")
            .doesNotContainKey("start_time")
            .doesNotContainKey("chart_data_ref")

        Assertions.assertThat<String?, Any?>(map(result.get("candidateListing")!!))
            .containsEntry("listingId", "binance-perp-btcusdt")
            .containsEntry("symbol", "BTCUSDT")
            .containsEntry("displayName", "BTC/USDT Perp")
            .containsEntry("assetClass", "crypto")
            .containsEntry("instrumentType", "perpetual_future")
            .containsEntry("productForm", "derivative")

        Assertions.assertThat<String?, Any?>(map(result.get("chartTarget")!!))
            .containsEntry("listingId", "binance-perp-btcusdt")
            .containsEntry("timeframe", "1d")
            .containsEntry("startTime", 1735689600L)
            .containsEntry("endTime", 1739836800L)
            .containsEntry("highlightStartTime", 1735689600L)
            .containsEntry("highlightEndTime", 1739836800L)

        Assertions.assertThat<String?, Any?>(map(result.get("window")!!))
            .containsEntry("startTime", 1735689600L)
            .containsEntry("endTime", 1739836800L)
            .containsEntry("windowSize", 48)

        Assertions.assertThat<String?, Any?>(map(result.get("metadata")!!))
            .containsEntry("marketType", "USD_M_FUTURES")
            .containsEntry("featureVersion", "chart-window-v1")
            .doesNotContainKey("market_type")
    }

    @Test
    fun resultSetUsesProgressiveContractPayloadWhenSearchEngineProvidesIt() {
        val response = SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            ChartSearchInputPattern(
                "equity",
                null,
                null,
                null,
                null,
                "common_stock",
                "cash",
                null,
                1,
                0.8,
                "image_fallback",
                java.util.List.of<Any>(java.util.Map.of("x", 0, "y", 0.22)),
                sourceChart()
            ),
            java.util.Map.of<String, Any?>("status", "succeeded", "resultCount", 2, "results", mutableListOf<Any>()),
            java.util.Map.of<String, Any?>("featureVersion", "chart-window-v1"),
            SearchEngineSearchResponse.Query(
                null,
                null,
                null,
                null,
                48,
                "fixed_window",
                48,
                null,
                null,
                "l2",
                "chart-window-v1"
            ),
            null,
            mutableListOf<SearchEngineSearchResponse.Warning>(),
            mutableListOf<String>(),
            null
        )

        val summary = ChartSearchResultPayloadMapper.summary(response, 2)
        val resultSet = ChartSearchResultPayloadMapper.resultSet(response, 2, summary)

        Assertions.assertThat<ChartSearchInputPattern?>(ChartSearchResultPayloadMapper.inputPattern(response))
            .extracting(
                ChartSearchInputPattern::assetClass,
                ChartSearchInputPattern::symbol,
                ChartSearchInputPattern::timeframe,
                ChartSearchInputPattern::instrumentType,
                ChartSearchInputPattern::productForm,
                ChartSearchInputPattern::extractionMethod
            )
            .containsExactly("equity", null, null, "common_stock", "cash", "image_fallback")
        Assertions.assertThat<ChartSearchSourceChart?>(ChartSearchResultPayloadMapper.inputPattern(response)!!.sourceChart)
            .isEqualTo(sourceChart())
        Assertions.assertThat<String?, Any?>(ChartSearchResultPayloadMapper.searchContext(response))
            .containsEntry("featureVersion", "chart-window-v1")
        Assertions.assertThat<String?, Any?>(map(ChartSearchResultPayloadMapper.queryFeature(response).get("query")!!))
            .containsEntry("symbol", null)
            .containsEntry("interval", null)
            .containsEntry("rangeStart", null)
            .containsEntry("rangeEnd", null)
        Assertions.assertThat<String?, Any?>(resultSet)
            .containsEntry("status", "succeeded")
            .containsEntry("resultCount", 2)
            .containsEntry("chartPreviewLimit", 4)
            .containsEntry("summary", summary)
    }

    @Test
    fun rejectsProgressiveResultWithDifferentCandidateAndChartTargetListingIds() {
        val resultSet = java.util.Map.of<String, Any?>(
            "status", "succeeded",
            "resultCount", 1,
            "results", java.util.List.of<MutableMap<String, MutableMap<String, String>>?>(
                java.util.Map.of<String?, MutableMap<String, String>?>(
                    "candidateListing", java.util.Map.of<String, String>("listingId", "binance-spot-btcusdt"),
                    "chartTarget", java.util.Map.of<String, String>("listingId", "binance-perp-btcusdt")
                )
            )
        )
        val response = SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            null,
            resultSet,
            null,
            null,
            null,
            mutableListOf<SearchEngineSearchResponse.Warning>(),
            mutableListOf<String>(),
            null
        )

        Assertions.assertThatThrownBy(ThrowingCallable {
            ChartSearchResultPayloadMapper.resultSet(
                response,
                1,
                java.util.Map.of<String, Any?>()
            )
        })
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("candidateListing.listingId")
    }

    private fun response(): SearchEngineSearchResponse {
        return SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            null,
            null,
            null,
            SearchEngineSearchResponse.Query(
                "GUAUSDT",
                "1d",
                Instant.parse("2026-04-12T00:00:00Z"),
                Instant.parse("2026-06-20T00:00:00Z"),
                48,
                "fixed_window",
                48,
                null,
                null,
                "l2",
                "chart-window-v1"
            ),
            SearchOptions(
                "fixed_window",
                "1d",
                48,
                null,
                null,
                null,
                "l2",
                1500,
                SearchEngineSearchResponse.Filters(
                    mutableListOf<String>("USD_M_FUTURES"),
                    "EXACT_TIMEFRAME",
                    "SAME_SYMBOL_ONLY",
                    "SAME_ASSET_CLASS",
                    "SAME_INSTRUMENT_TYPE",
                    "SAME_PRODUCT_FORM",
                    null,
                    null,
                    mutableListOf<String>(),
                    null,
                    BigDecimal("10000000000"),
                    null,
                    null
                ),
                SearchEngineSearchResponse.RerankWeights(0.3, 0.3, 0.2, 0.05, 0.15, null, null)
            ),
            java.util.List.of<SearchEngineSearchResponse.Warning>(
                SearchEngineSearchResponse.Warning(
                    "low_image_quality",
                    "Image quality is low."
                )
            ),
            mutableListOf<String>(),
            java.util.List.of<SearchEngineSearchResponse.Result>(
                SearchEngineSearchResponse.Result(
                    1,
                    0.87,
                    CandidateListingDto(
                        "binance-perp-btcusdt",
                        "BTCUSDT",
                        "BTC/USDT Perp",
                        "crypto",
                        "BINANCE",
                        "USD_M_FUTURES",
                        "perpetual_future",
                        "derivative",
                        "binance",
                        "USDT"
                    ),
                    ChartTarget(
                        "binance-perp-btcusdt",
                        "1d",
                        1735689600L,
                        1739836800L,
                        1735689600L,
                        1739836800L
                    ),
                    "BTCUSDT",
                    "1d",
                    Instant.parse("2025-01-01T00:00:00Z"),
                    Instant.parse("2025-02-18T00:00:00Z"),
                    SearchEngineSearchResponse.Window("fixed_window", 48, null, null, null),
                    0.184,
                    0.87,
                    Scores(0.87, 0.91, 0.84, 0.78, 0.66, 0.52, null, null),
                    SearchEngineSearchResponse.Metadata(
                        "USD_M_FUTURES",
                        12.4,
                        0.038,
                        BigDecimal("18000000000"),
                        BigDecimal("44000000000"),
                        BigDecimal("3450000000000"),
                        2.7,
                        0.18,
                        "chart-window-v1"
                    ),
                    "ohlcv:BTCUSDT:1d:2025-01-01T00:00:00Z:2025-02-18T00:00:00Z",
                    "Similar fixed window."
                )
            )
        )
    }

    private fun sourceChart(): ChartSearchSourceChart {
        return ChartSearchSourceChart(
            "image",
            "stock",
            "온코닉테라퓨틱스",
            null,
            "KRX",
            "1d",
            ChartSearchSourceDateRange(
                Instant.parse("2025-08-06T15:00:00Z"),
                Instant.parse("2026-08-05T15:00:00Z")
            ),
            "common_stock",
            "cash",
            "candlestick",
            0.9,
            mutableListOf<String>("25/08/07", "10/01", "08/06"),
            true
        )
    }

    private fun map(value: Any): MutableMap<String, Any?> { return value as MutableMap<String, Any?> }

    private fun list(value: Any?): MutableList<Any?>? { return value as MutableList<Any?>? }
}
