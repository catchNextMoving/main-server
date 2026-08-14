package wcwdfu.weasel.search.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;
import wcwdfu.weasel.search.domain.ChartSearchSourceChart;

class SearchEngineSearchResponseTest {

    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder()
        .findAndAddModules()
        .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
        .build();

    @Test
    void candidateListingKeepsStrictUnknownFieldValidation() {
        String json = """
            {
              "status": "ok",
              "results": [{
                "rank": 1,
                "candidateListing": {
                  "listingId": "binance-spot-btcusdt",
                  "symbol": "BTCUSDT",
                  "displayName": "BTC/USDT",
                  "assetClass": "crypto",
                  "productForm": "cash",
                  "unexpected": true
                }
              }]
            }
            """;

        assertThatThrownBy(() -> OBJECT_MAPPER.readValue(json, SearchEngineSearchResponse.class))
            .hasMessageContaining("unexpected");
    }

    @Test
    void allowsLegacyInputPatternWithoutExtractionMethod() throws Exception {
        String json = """
            {
              "status": "ok",
              "request_id": "legacy-100",
              "input_pattern": {
                "symbol": "BTCUSDT",
                "timeframe": "1h",
                "points": [0.22, 0.2]
              },
              "search_context": {}
            }
            """;

        SearchEngineSearchResponse response = OBJECT_MAPPER.readValue(json, SearchEngineSearchResponse.class);

        assertThat(response.inputPattern().symbol()).isEqualTo("BTCUSDT");
        assertThat(response.inputPattern().extractionMethod()).isNull();
        assertThat(response.inputPattern().points()).containsExactly(0.22, 0.2);
        assertThat(response.inputPattern().sourceChart()).isNull();
    }

    @Test
    void deserializesExternalSourceChartWithNullableQueryMetadata() throws Exception {
        String json = """
            {
              "status": "ok",
              "request_id": "stock-100",
              "query_source": "image_extracted",
              "input_pattern": {
                "assetClass": "crypto",
                "market": "BINANCE_USDT_FUTURES",
                "symbol": null,
                "exchange": "BINANCE",
                "timeframe": null,
                "instrumentType": "perpetual",
                "dataProvider": "binance",
                "pointCount": 48,
                "extractionConfidence": 0.9,
                "extractionMethod": "image_fallback",
                "points": [{"x": 0, "y": 0.22}],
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
                  "visibleTimeTicks": ["25/08/07", "10/01", "12/01", "02/02", "04/01", "06/01", "08/06"],
                  "dateRangeIsInferred": true
                }
              },
              "search_context": {
                "querySource": "image_extracted",
                "sourceChart": {
                  "sourceType": "image",
                  "symbol": null,
                  "exchange": "KRX"
                }
              },
              "query": {
                "symbol": null,
                "interval": null,
                "range_start": null,
                "range_end": null
              },
              "warnings": [],
              "missing_fields": []
            }
            """;

        SearchEngineSearchResponse response = OBJECT_MAPPER.readValue(json, SearchEngineSearchResponse.class);

        assertThat(response.status()).isEqualTo("ok");
        assertThat(response.querySource()).isEqualTo("image_extracted");
        assertThat(response.query())
            .extracting(
                SearchEngineSearchResponse.Query::symbol,
                SearchEngineSearchResponse.Query::interval,
                SearchEngineSearchResponse.Query::rangeStart,
                SearchEngineSearchResponse.Query::rangeEnd
            )
            .containsOnlyNulls();
        assertThat(response.inputPattern())
            .extracting(ChartSearchInputPattern::symbol, ChartSearchInputPattern::timeframe)
            .containsOnlyNulls();

        ChartSearchSourceChart sourceChart = response.inputPattern().sourceChart();
        assertThat(sourceChart.sourceType()).isEqualTo("image");
        assertThat(sourceChart.assetClass()).isEqualTo("equity");
        assertThat(sourceChart.instrumentName()).isEqualTo("온코닉테라퓨틱스");
        assertThat(sourceChart.symbol()).isNull();
        assertThat(sourceChart.exchange()).isEqualTo("KRX");
        assertThat(sourceChart.interval()).isEqualTo("1d");
        assertThat(sourceChart.dateRange().startTime()).isEqualTo(Instant.parse("2025-08-06T15:00:00Z"));
        assertThat(sourceChart.dateRange().endTime()).isEqualTo(Instant.parse("2026-08-05T15:00:00Z"));
        assertThat(sourceChart.instrumentType()).isEqualTo("common_stock");
        assertThat(sourceChart.productForm()).isEqualTo("cash");
        assertThat(sourceChart.chartType()).isEqualTo("candlestick");
        assertThat(sourceChart.confidence()).isEqualTo(0.9);
        assertThat(sourceChart.visibleTimeTicks())
            .containsExactly("25/08/07", "10/01", "12/01", "02/02", "04/01", "06/01", "08/06");
        assertThat(sourceChart.dateRangeIsInferred()).isTrue();
    }

    @Test
    void deserializesAnalysisSearchResponseContract() throws Exception {
        String json = """
            {
              "status": "ok",
              "request_id": "100",
              "search_profile": "fixed_window",
              "query_source": "image_extracted",
              "input_pattern": {
                "assetClass": "crypto",
                "market": "BINANCE_USDT_FUTURES",
                "symbol": "BTCUSDT",
                "exchange": "BINANCE",
                "timeframe": "1h",
                "instrumentType": "perpetual",
                "productForm": "derivative",
                "dataProvider": "binance",
                "extractionMethod": "database_with_image_tail",
                "points": [{"x": 0, "y": 0.22}]
              },
              "result_set": {
                "status": "succeeded",
                "resultCount": 1,
                "chartPreviewLimit": 4,
                "results": []
              },
              "search_context": {
                "request_id": "100",
                "featureVersion": "chart-window-v1",
                "featureVector": [0.0, 0.12]
              },
              "query": {
                "symbol": "BTCUSDT",
                "interval": "1h",
                "range_start": "2026-01-01T00:00:00Z",
                "range_end": "2026-01-02T16:00:00Z",
                "detected_candle_count": 48,
                "search_profile": "fixed_window",
                "window_size": 48,
                "distance_metric": "l2",
                "feature_version": "chart-window-v1"
              },
              "search_options": {
                "search_profile": "fixed_window",
                "interval": "1h",
                "window_size": 48,
                "distance_metric": "l2",
                "top_k": 1500,
                "filters": {
                  "market_types": ["USD_M_FUTURES"],
                  "timeframe_mode": "EXACT_TIMEFRAME",
                  "symbol_mode": "SAME_SYMBOL_ONLY",
                  "asset_scope": "SAME_ASSET_CLASS",
                  "instrument_type_scope": "SAME_INSTRUMENT_TYPE",
                  "product_form_scope": "SAME_PRODUCT_FORM",
                  "start_time_from": "2024-01-01T00:00:00Z",
                  "end_time_to": "2026-01-01T00:00:00Z",
                  "exclude_symbols": ["DOGEUSDT"],
                  "min_avg_quote_volume": 1000000,
                  "min_max_quote_volume": 10000000000,
                  "min_total_quote_volume": 100000000000,
                  "min_volume_spike_ratio": 2.5
                },
                "rerank_weights": {
                  "price_shape": 0.3,
                  "candle_shape": 0.25,
                  "wick": 0.15,
                  "volatility": 0.0,
                  "volume_pattern": 0.05
                }
              },
              "warnings": [
                {
                  "code": "low_image_quality",
                  "message": "Image quality is low."
                }
              ],
              "missing_fields": [],
              "results": [
                {
                  "rank": 1,
                  "similarityScore": 0.87,
                  "candidateListing": {
                    "listingId": "binance-perp-ethusdt",
                    "symbol": "ETHUSDT",
                    "displayName": "ETH/USDT Perp",
                    "assetClass": "crypto",
                    "exchange": "BINANCE",
                    "marketType": "USD_M_FUTURES",
                    "instrumentType": "perpetual_future",
                    "productForm": "derivative",
                    "dataProvider": "binance",
                    "currency": "USDT"
                  },
                  "chartTarget": {
                    "listingId": "binance-perp-ethusdt",
                    "timeframe": "1h",
                    "startTime": 1709251200,
                    "endTime": 1709942400,
                    "highlightStartTime": 1709251200,
                    "highlightEndTime": 1709942400
                  },
                  "symbol": "ETHUSDT",
                  "interval": "1h",
                  "start_time": "2024-03-01T00:00:00Z",
                  "end_time": "2024-03-09T00:00:00Z",
                  "window": {
                    "search_profile": "fixed_window",
                    "window_size": 48
                  },
                  "distance": 0.184,
                  "score": 0.87,
                  "scores": {
                    "total": 0.87,
                    "price_shape": 0.91,
                    "candle_shape": 0.84,
                    "wick": 0.78,
                    "volatility": 0.66,
                    "volume_pattern": 0.52
                  },
                  "metadata": {
                    "market_type": "USD_M_FUTURES",
                    "price_change_pct": 12.4,
                    "volatility": 0.038,
                    "avg_quote_volume": 18000000000,
                    "max_quote_volume": 44000000000,
                    "total_quote_volume": 3450000000000,
                    "volume_spike_ratio": 2.7,
                    "volume_trend_slope": 0.18,
                    "feature_version": "chart-window-v1"
                  },
                  "chart_data_ref": "ohlcv:ETHUSDT:1h:2024-03-01T00:00:00Z:2024-03-09T00:00:00Z",
                  "explanation": "Similar fixed window."
                }
              ]
            }
            """;

        SearchEngineSearchResponse response = OBJECT_MAPPER.readValue(json, SearchEngineSearchResponse.class);

        assertThat(response.searchProfile()).isEqualTo("fixed_window");
        assertThat(response.inputPattern())
            .extracting(
                ChartSearchInputPattern::assetClass,
                ChartSearchInputPattern::market,
                ChartSearchInputPattern::symbol,
                ChartSearchInputPattern::exchange,
                ChartSearchInputPattern::timeframe,
                ChartSearchInputPattern::instrumentType,
                ChartSearchInputPattern::productForm,
                ChartSearchInputPattern::dataProvider,
                ChartSearchInputPattern::extractionMethod
            )
            .containsExactly(
                "crypto",
                "BINANCE_USDT_FUTURES",
                "BTCUSDT",
                "BINANCE",
                "1h",
                "perpetual",
                "derivative",
                "binance",
                "database_with_image_tail"
            );
        assertThat(response.resultSet()).containsEntry("resultCount", 1);
        assertThat(response.searchContext()).containsEntry("featureVersion", "chart-window-v1");
        assertThat(response.query().windowSize()).isEqualTo(48);
        assertThat(response.searchOptions().filters().minMaxQuoteVolume())
            .isEqualByComparingTo(new BigDecimal("10000000000"));
        assertThat(response.searchOptions().filters().marketTypes()).containsExactly("USD_M_FUTURES");
        assertThat(response.searchOptions().filters().timeframeMode()).isEqualTo("EXACT_TIMEFRAME");
        assertThat(response.searchOptions().filters().symbolMode()).isEqualTo("SAME_SYMBOL_ONLY");
        assertThat(response.searchOptions().filters().assetScope()).isEqualTo("SAME_ASSET_CLASS");
        assertThat(response.searchOptions().filters().instrumentTypeScope()).isEqualTo("SAME_INSTRUMENT_TYPE");
        assertThat(response.searchOptions().filters().productFormScope()).isEqualTo("SAME_PRODUCT_FORM");
        assertThat(response.warnings())
            .extracting(SearchEngineSearchResponse.Warning::code)
            .containsExactly("low_image_quality");
        assertThat(response.results()).hasSize(1);
        SearchEngineSearchResponse.Result result = response.results().get(0);
        assertThat(result.candidateListing().listingId()).isEqualTo("binance-perp-ethusdt");
        assertThat(result.candidateListing().productForm()).isEqualTo("derivative");
        assertThat(result.chartTarget().listingId()).isEqualTo(result.candidateListing().listingId());
        assertThat(result.startTime()).isEqualTo(Instant.parse("2024-03-01T00:00:00Z"));
        assertThat(result.window().searchProfile()).isEqualTo("fixed_window");
        assertThat(result.window().windowSize()).isEqualTo(48);
        assertThat(result.scores().total()).isEqualTo(0.87);
        assertThat(result.metadata().featureVersion()).isEqualTo("chart-window-v1");
    }
}
