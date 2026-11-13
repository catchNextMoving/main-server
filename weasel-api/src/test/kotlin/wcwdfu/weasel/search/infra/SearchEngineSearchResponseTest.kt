package wcwdfu.weasel.search.infra

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.json.JsonMapper
import wcwdfu.weasel.search.domain.ChartSearchInputPattern
import wcwdfu.weasel.search.domain.ChartSearchSourceChart
import wcwdfu.weasel.search.service.ChartSearchClarificationContract
import java.math.BigDecimal
import java.time.Instant

class SearchEngineSearchResponseTest {
    @Test
    fun acceptsNullWarningElementsBeforeClarificationNormalizesThem() {
        val json = """{"status":"needs_clarification","request_id":"nullable-warnings","warnings":[null,{"code":"image_replacement_required","message":"Replace image"},null],"missing_fields":["image"]}"""

        val response = OBJECT_MAPPER.readValue(json, SearchEngineSearchResponse::class.java)
        val warnings = ChartSearchClarificationContract.warningCodes(response.warnings, null)

        Assertions.assertThat(response.warnings).hasSize(3)
        Assertions.assertThat(response.warnings!![0]).isNull()
        Assertions.assertThat(warnings).isEqualTo(listOf(mapOf("code" to "image_replacement_required")))
    }

    @Test
    fun preservesSnakeCaseResultFieldsWhenSerializingEngineResponse() {
        val json = """{"status":"ok","results":[{"rank":1,"start_time":"2025-01-01T00:00:00Z","end_time":"2025-01-02T00:00:00Z","chart_data_ref":"chart-reference"}]}"""
        val response = OBJECT_MAPPER.readValue(json, SearchEngineSearchResponse::class.java)

        val result = OBJECT_MAPPER.readTree(OBJECT_MAPPER.writeValueAsString(response)).path("results").path(0)

        Assertions.assertThat(result.has("start_time")).isTrue()
        Assertions.assertThat(result.has("end_time")).isTrue()
        Assertions.assertThat(result.path("chart_data_ref").asText()).isEqualTo("chart-reference")
        Assertions.assertThat(result.has("startTime")).isFalse()
        Assertions.assertThat(result.has("endTime")).isFalse()
        Assertions.assertThat(result.has("chartDataRef")).isFalse()
    }

    @Test
    fun candidateListingKeepsStrictUnknownFieldValidation() {
        val json: String = """{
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
}"""

        Assertions.assertThatThrownBy(ThrowingCallable {
            OBJECT_MAPPER.readValue<SearchEngineSearchResponse?>(
                json,
                SearchEngineSearchResponse::class.java
            )
        })
            .hasMessageContaining("unexpected")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun allowsLegacyInputPatternWithoutExtractionMethod() {
        val json: String = """{
  "status": "ok",
  "request_id": "legacy-100",
  "input_pattern": {
    "symbol": "BTCUSDT",
    "timeframe": "1h",
    "points": [0.22, 0.2]
  },
  "search_context": {}
}"""

        val response: SearchEngineSearchResponse =
            OBJECT_MAPPER.readValue<SearchEngineSearchResponse?>(json, SearchEngineSearchResponse::class.java)

        Assertions.assertThat(response.inputPattern!!.symbol).isEqualTo("BTCUSDT")
        Assertions.assertThat(response.inputPattern.extractionMethod).isNull()
        Assertions.assertThat<Any?>(response.inputPattern.points).containsExactly(0.22, 0.2)
        Assertions.assertThat<ChartSearchSourceChart?>(response.inputPattern.sourceChart).isNull()
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun deserializesExternalSourceChartWithNullableQueryMetadata() {
        val json: String = """{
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
}"""

        val response: SearchEngineSearchResponse =
            OBJECT_MAPPER.readValue<SearchEngineSearchResponse?>(json, SearchEngineSearchResponse::class.java)

        Assertions.assertThat(response.status).isEqualTo("ok")
        Assertions.assertThat(response.querySource).isEqualTo("image_extracted")
        Assertions.assertThat<SearchEngineSearchResponse.Query?>(response.query)
            .extracting(
                SearchEngineSearchResponse.Query::symbol,
                SearchEngineSearchResponse.Query::interval,
                SearchEngineSearchResponse.Query::rangeStart,
                SearchEngineSearchResponse.Query::rangeEnd
            )
            .containsOnlyNulls()
        Assertions.assertThat<ChartSearchInputPattern?>(response.inputPattern)
            .extracting(ChartSearchInputPattern::symbol, ChartSearchInputPattern::timeframe)
            .containsOnlyNulls()

        val sourceChart = response.inputPattern!!.sourceChart
        Assertions.assertThat(sourceChart!!.sourceType).isEqualTo("image")
        Assertions.assertThat(sourceChart.assetClass).isEqualTo("equity")
        Assertions.assertThat(sourceChart.instrumentName).isEqualTo("온코닉테라퓨틱스")
        Assertions.assertThat(sourceChart.symbol).isNull()
        Assertions.assertThat(sourceChart.exchange).isEqualTo("KRX")
        Assertions.assertThat(sourceChart.interval).isEqualTo("1d")
        Assertions.assertThat(sourceChart.dateRange!!.startTime).isEqualTo(Instant.parse("2025-08-06T15:00:00Z"))
        Assertions.assertThat(sourceChart.dateRange!!.endTime).isEqualTo(Instant.parse("2026-08-05T15:00:00Z"))
        Assertions.assertThat(sourceChart.instrumentType).isEqualTo("common_stock")
        Assertions.assertThat(sourceChart.productForm).isEqualTo("cash")
        Assertions.assertThat(sourceChart.chartType).isEqualTo("candlestick")
        Assertions.assertThat(sourceChart.confidence).isEqualTo(0.9)
        Assertions.assertThat<String?>(sourceChart.visibleTimeTicks)
            .containsExactly("25/08/07", "10/01", "12/01", "02/02", "04/01", "06/01", "08/06")
        Assertions.assertThat(sourceChart.dateRangeIsInferred).isTrue()
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun deserializesAnalysisSearchResponseContract() {
        val json: String = """{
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
}"""

        val response: SearchEngineSearchResponse =
            OBJECT_MAPPER.readValue<SearchEngineSearchResponse?>(json, SearchEngineSearchResponse::class.java)

        Assertions.assertThat(response.searchProfile).isEqualTo("fixed_window")
        Assertions.assertThat<ChartSearchInputPattern?>(response.inputPattern)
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
            )
        Assertions.assertThat<String?, Any?>(response.resultSet).containsEntry("resultCount", 1)
        Assertions.assertThat<String?, Any?>(response.searchContext).containsEntry("featureVersion", "chart-window-v1")
        Assertions.assertThat(response.query!!.windowSize).isEqualTo(48)
        Assertions.assertThat(response.searchOptions!!.filters!!.minMaxQuoteVolume)
            .isEqualByComparingTo(BigDecimal("10000000000"))
        Assertions.assertThat<String?>(response.searchOptions.filters.marketTypes).containsExactly("USD_M_FUTURES")
        Assertions.assertThat(response.searchOptions.filters.timeframeMode).isEqualTo("EXACT_TIMEFRAME")
        Assertions.assertThat(response.searchOptions.filters.symbolMode).isEqualTo("SAME_SYMBOL_ONLY")
        Assertions.assertThat(response.searchOptions.filters.assetScope).isEqualTo("SAME_ASSET_CLASS")
        Assertions.assertThat(response.searchOptions.filters.instrumentTypeScope).isEqualTo("SAME_INSTRUMENT_TYPE")
        Assertions.assertThat(response.searchOptions.filters.productFormScope).isEqualTo("SAME_PRODUCT_FORM")
        Assertions.assertThat<SearchEngineSearchResponse.Warning?>(response.warnings)
            .extracting<String?, RuntimeException?>(SearchEngineSearchResponse.Warning::code)
            .containsExactly("low_image_quality")
        Assertions.assertThat<SearchEngineSearchResponse.Result?>(response.results).hasSize(1)
        val result = response.results!!.get(0)
        Assertions.assertThat(result.candidateListing!!.listingId).isEqualTo("binance-perp-ethusdt")
        Assertions.assertThat(result.candidateListing.productForm).isEqualTo("derivative")
        Assertions.assertThat(result.chartTarget!!.listingId).isEqualTo(result.candidateListing.listingId)
        Assertions.assertThat(result.startTime).isEqualTo(Instant.parse("2024-03-01T00:00:00Z"))
        Assertions.assertThat(result.window!!.searchProfile).isEqualTo("fixed_window")
        Assertions.assertThat(result.window.windowSize).isEqualTo(48)
        Assertions.assertThat(result.scores!!.total).isEqualTo(0.87)
        Assertions.assertThat(result.metadata!!.featureVersion).isEqualTo("chart-window-v1")
    }

    companion object {
        private val OBJECT_MAPPER: ObjectMapper = JsonMapper.builder()
            .findAndAddModules()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build()
    }
}
