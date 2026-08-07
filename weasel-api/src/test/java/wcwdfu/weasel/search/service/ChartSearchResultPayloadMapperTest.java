package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;
import wcwdfu.weasel.search.domain.ChartSearchSourceChart;
import wcwdfu.weasel.search.domain.ChartSearchSourceDateRange;
import wcwdfu.weasel.search.infra.CandidateListingDto;
import wcwdfu.weasel.search.infra.SearchEngineSearchResponse;

class ChartSearchResultPayloadMapperTest {

    @Test
    void resultSetUsesFrontendContractInsteadOfSearchEngineWireShape() {
        SearchEngineSearchResponse response = response();

        Map<String, Object> summary = ChartSearchResultPayloadMapper.summary(response, 1);
        Map<String, Object> resultSet = ChartSearchResultPayloadMapper.resultSet(response, 1, summary);

        assertThat(resultSet)
            .containsEntry("status", "ok")
            .containsEntry("searchProfile", "fixed_window")
            .containsEntry("querySource", "image_extracted")
            .containsEntry("resultCount", 1)
            .containsEntry("warnings", List.of("low_image_quality"))
            .containsKey("appliedOptions")
            .doesNotContainKey("searchOptions");

        assertThat(map(resultSet.get("query")))
            .containsEntry("rangeStart", Instant.parse("2026-04-12T00:00:00Z"))
            .containsEntry("windowSize", 48)
            .doesNotContainKey("range_start");

        assertThat(map(map(resultSet.get("appliedOptions")).get("filters")))
            .containsEntry("symbolMode", "SAME_SYMBOL_ONLY")
            .containsEntry("assetScope", "SAME_ASSET_CLASS")
            .containsEntry("instrumentTypeScope", "SAME_INSTRUMENT_TYPE")
            .containsEntry("productFormScope", "SAME_PRODUCT_FORM")
            .containsEntry("timeframeMode", "EXACT_TIMEFRAME");

        Map<String, Object> result = map(list(resultSet.get("results")).get(0));
        assertThat(result)
            .containsEntry("startTime", Instant.parse("2025-01-01T00:00:00Z"))
            .containsEntry("similarityScore", 0.87)
            .containsEntry("chartDataRef", "ohlcv:BTCUSDT:1d:2025-01-01T00:00:00Z:2025-02-18T00:00:00Z")
            .containsKey("candidateListing")
            .containsKey("chartTarget")
            .doesNotContainKeys("market", "listingId")
            .doesNotContainKey("start_time")
            .doesNotContainKey("chart_data_ref");

        assertThat(map(result.get("candidateListing")))
            .containsEntry("listingId", "binance-perp-btcusdt")
            .containsEntry("symbol", "BTCUSDT")
            .containsEntry("displayName", "BTC/USDT Perp")
            .containsEntry("assetClass", "crypto")
            .containsEntry("instrumentType", "perpetual_future")
            .containsEntry("productForm", "derivative");

        assertThat(map(result.get("chartTarget")))
            .containsEntry("listingId", "binance-perp-btcusdt")
            .containsEntry("timeframe", "1d")
            .containsEntry("startTime", 1735689600L)
            .containsEntry("endTime", 1739836800L)
            .containsEntry("highlightStartTime", 1735689600L)
            .containsEntry("highlightEndTime", 1739836800L);

        assertThat(map(result.get("window")))
            .containsEntry("startTime", 1735689600L)
            .containsEntry("endTime", 1739836800L)
            .containsEntry("windowSize", 48);

        assertThat(map(result.get("metadata")))
            .containsEntry("marketType", "USD_M_FUTURES")
            .containsEntry("featureVersion", "chart-window-v1")
            .doesNotContainKey("market_type");
    }

    @Test
    void resultSetUsesProgressiveContractPayloadWhenSearchEngineProvidesIt() {
        SearchEngineSearchResponse response = new SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            new ChartSearchInputPattern(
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
                List.of(Map.of("x", 0, "y", 0.22)),
                sourceChart()
            ),
            Map.of("status", "succeeded", "resultCount", 2, "results", List.of()),
            Map.of("featureVersion", "chart-window-v1"),
            new SearchEngineSearchResponse.Query(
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
            List.of(),
            List.of(),
            null
        );

        Map<String, Object> summary = ChartSearchResultPayloadMapper.summary(response, 2);
        Map<String, Object> resultSet = ChartSearchResultPayloadMapper.resultSet(response, 2, summary);

        assertThat(ChartSearchResultPayloadMapper.inputPattern(response))
            .extracting(
                ChartSearchInputPattern::assetClass,
                ChartSearchInputPattern::symbol,
                ChartSearchInputPattern::timeframe,
                ChartSearchInputPattern::instrumentType,
                ChartSearchInputPattern::productForm,
                ChartSearchInputPattern::extractionMethod
            )
            .containsExactly("equity", null, null, "common_stock", "cash", "image_fallback");
        assertThat(ChartSearchResultPayloadMapper.inputPattern(response).sourceChart())
            .isEqualTo(sourceChart());
        assertThat(ChartSearchResultPayloadMapper.searchContext(response))
            .containsEntry("featureVersion", "chart-window-v1");
        assertThat(map(ChartSearchResultPayloadMapper.queryFeature(response).get("query")))
            .containsEntry("symbol", null)
            .containsEntry("interval", null)
            .containsEntry("rangeStart", null)
            .containsEntry("rangeEnd", null);
        assertThat(resultSet)
            .containsEntry("status", "succeeded")
            .containsEntry("resultCount", 2)
            .containsEntry("chartPreviewLimit", 4)
            .containsEntry("summary", summary);
    }

    @Test
    void rejectsProgressiveResultWithDifferentCandidateAndChartTargetListingIds() {
        Map<String, Object> resultSet = Map.of(
            "status", "succeeded",
            "resultCount", 1,
            "results", List.of(Map.of(
                "candidateListing", Map.of("listingId", "binance-spot-btcusdt"),
                "chartTarget", Map.of("listingId", "binance-perp-btcusdt")
            ))
        );
        SearchEngineSearchResponse response = new SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            null,
            resultSet,
            null,
            null,
            null,
            List.of(),
            List.of(),
            null
        );

        assertThatThrownBy(() -> ChartSearchResultPayloadMapper.resultSet(response, 1, Map.of()))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("candidateListing.listingId");
    }

    private SearchEngineSearchResponse response() {
        return new SearchEngineSearchResponse(
            "ok",
            "100",
            "fixed_window",
            "image_extracted",
            null,
            null,
            null,
            new SearchEngineSearchResponse.Query(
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
            new SearchEngineSearchResponse.SearchOptions(
                "fixed_window",
                "1d",
                48,
                null,
                null,
                null,
                "l2",
                1500,
                new SearchEngineSearchResponse.Filters(
                    List.of("USD_M_FUTURES"),
                    "EXACT_TIMEFRAME",
                    "SAME_SYMBOL_ONLY",
                    "SAME_ASSET_CLASS",
                    "SAME_INSTRUMENT_TYPE",
                    "SAME_PRODUCT_FORM",
                    null,
                    null,
                    List.of(),
                    null,
                    new BigDecimal("10000000000"),
                    null,
                    null
                ),
                new SearchEngineSearchResponse.RerankWeights(0.3, 0.3, 0.2, 0.05, 0.15, null, null)
            ),
            List.of(new SearchEngineSearchResponse.Warning("low_image_quality", "Image quality is low.")),
            List.of(),
            List.of(new SearchEngineSearchResponse.Result(
                1,
                0.87,
                new CandidateListingDto(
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
                new SearchEngineSearchResponse.ChartTarget(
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
                new SearchEngineSearchResponse.Window("fixed_window", 48, null, null, null),
                0.184,
                0.87,
                new SearchEngineSearchResponse.Scores(0.87, 0.91, 0.84, 0.78, 0.66, 0.52, null, null),
                new SearchEngineSearchResponse.Metadata(
                    "USD_M_FUTURES",
                    12.4,
                    0.038,
                    new BigDecimal("18000000000"),
                    new BigDecimal("44000000000"),
                    new BigDecimal("3450000000000"),
                    2.7,
                    0.18,
                    "chart-window-v1"
                ),
                "ohlcv:BTCUSDT:1d:2025-01-01T00:00:00Z:2025-02-18T00:00:00Z",
                "Similar fixed window."
            ))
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
            List.of("25/08/07", "10/01", "08/06"),
            true
        );
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private List<Object> list(Object value) {
        return (List<Object>) value;
    }
}
