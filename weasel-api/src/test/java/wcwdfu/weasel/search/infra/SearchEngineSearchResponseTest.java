package wcwdfu.weasel.search.infra;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.math.BigDecimal;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import wcwdfu.weasel.search.domain.ChartSearchInputPattern;

class SearchEngineSearchResponseTest {

    private static final ObjectMapper OBJECT_MAPPER = JsonMapper.builder()
        .findAndAddModules()
        .build();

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
                "symbol": "BTCUSDT",
                "timeframe": "1h",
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
                ChartSearchInputPattern::symbol,
                ChartSearchInputPattern::extractionMethod
            )
            .containsExactly("BTCUSDT", "database_with_image_tail");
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
        assertThat(response.warnings())
            .extracting(SearchEngineSearchResponse.Warning::code)
            .containsExactly("low_image_quality");
        assertThat(response.results()).hasSize(1);
        SearchEngineSearchResponse.Result result = response.results().get(0);
        assertThat(result.startTime()).isEqualTo(Instant.parse("2024-03-01T00:00:00Z"));
        assertThat(result.window().searchProfile()).isEqualTo("fixed_window");
        assertThat(result.window().windowSize()).isEqualTo(48);
        assertThat(result.scores().total()).isEqualTo(0.87);
        assertThat(result.metadata().featureVersion()).isEqualTo("chart-window-v1");
    }
}
