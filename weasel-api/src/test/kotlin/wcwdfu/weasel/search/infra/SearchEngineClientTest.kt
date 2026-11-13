package wcwdfu.weasel.search.infra

import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import tools.jackson.databind.cfg.DateTimeFeature
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketTimeoutException
import java.time.Instant
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.micrometer.core.instrument.observation.DefaultMeterObservationHandler
import io.micrometer.observation.ObservationRegistry
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.core.io.ByteArrayResource
import org.springframework.web.client.ResourceAccessException
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatAttachmentType
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatMessageRole
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.chat.storage.StoredChatAttachmentContent
import wcwdfu.weasel.search.config.SearchEngineProperties
import wcwdfu.weasel.search.domain.ChartSearchEffectiveOptions
import wcwdfu.weasel.search.domain.ChartSearchAssetScope
import wcwdfu.weasel.search.domain.ChartSearchErrorCode
import wcwdfu.weasel.search.domain.ChartSearchInstrumentTypeScope
import wcwdfu.weasel.search.domain.ChartSearchMarketScope
import wcwdfu.weasel.search.domain.ChartSearchMode
import wcwdfu.weasel.search.domain.ChartSearchRequest
import wcwdfu.weasel.search.domain.ChartSearchInputPattern
import wcwdfu.weasel.search.domain.ChartSearchSourceChart
import wcwdfu.weasel.search.domain.ChartSearchSourceDateRange
import wcwdfu.weasel.search.domain.ChartSearchSymbolMode
import wcwdfu.weasel.search.domain.ChartSearchTimeframeMode

import com.sun.net.httpserver.HttpExchange
import io.micrometer.core.instrument.Tag
import io.micrometer.core.instrument.Timer
import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowingConsumer
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import wcwdfu.weasel.chat.domain.*
import wcwdfu.weasel.search.domain.*
import wcwdfu.weasel.user.account.domain.AccountTier
import wcwdfu.weasel.user.account.domain.UserAccount
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.function.Consumer

class SearchEngineClientTest {
    @Test
    @kotlin.Throws(IOException::class)
    fun guestCallsDoNotRetryRetryableFailures() {
        val attempts: AtomicInteger = AtomicInteger()
        TestSearchEngineServer.start(SearchEngineClientTest.Handler { exchange: HttpExchange ->
            attempts.incrementAndGet()
            respond(exchange, 503, "{\"error\":{\"code\":\"IDEMPOTENCY_STORE_UNAVAILABLE\",\"message\":\"offline\"}}")
        }).use { server ->
            val client = client(server)
            Assertions.assertThatThrownBy(ThrowingCallable {
                client.inputPatternOnce(
                    SearchEngineSearchRequest.forGuest("guest-test", "v1"),
                    "chart.png", imageContent(), Duration.ofSeconds(2)
                )
            }).isInstanceOf(SearchEngineRequestException::class.java)
            Assertions.assertThat(attempts.get()).isEqualTo(1)
        }
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun guestReadTimeoutUsesRemainingBudgetWithoutRetry() {
        val attempts: AtomicInteger = AtomicInteger()
        TestSearchEngineServer.start(SearchEngineClientTest.Handler { exchange: HttpExchange ->
            attempts.incrementAndGet()
            exchange.requestBody.readAllBytes()
            delay(250)
            respond(exchange, 200, "{\"status\":\"not_found\",\"request_id\":\"guest-test\"}")
        }).use { server ->
            val client = client(server)
            Assertions.assertThatThrownBy(ThrowingCallable {
                client.resultsOnce(
                    SearchEngineResultsRequest(
                        "guest-test", AccountTier.FREE,
                        null, java.util.Map.of<String, Any?>(), null
                    ), Duration.ofMillis(100)
                )
            })
                .isInstanceOfSatisfying<SearchEngineRequestException?>(
                    SearchEngineRequestException::class.java,
                    Consumer { error: SearchEngineRequestException ->
                        Assertions.assertThat<ChartSearchErrorCode?>(error.publicErrorCode()).isEqualTo(
                            ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT
                        )
                    })
            Assertions.assertThat(attempts.get()).isEqualTo(1)
        }
    }

    @ParameterizedTest
    @CsvSource("true", "false")
    @kotlin.Throws(IOException::class)
    fun imageReplacementIsReturnedWithoutRetryForBothSearchEndpoints(progressive: Boolean) {
        val attempts: AtomicInteger = AtomicInteger()
        TestSearchEngineServer.start(SearchEngineClientTest.Handler { exchange: HttpExchange ->
            attempts.incrementAndGet()
            respond(
                exchange, 200, """{
  "status": "needs_clarification",
  "warnings": [{"code": "image_replacement_required",
    "message": "차트정보를 인식할 수 없습니다. 다른 이미지를 첨부해 주세요."}],
  "missing_fields": ["image"]
}"""
            )
        }).use { server ->
            val client = client(server)
            val response = if (progressive)
                client.inputPattern(SearchEngineSearchRequest.from(request()), "chart.png", imageContent())
            else
                client.search(request(), imageContent())

            Assertions.assertThat(attempts.get()).isEqualTo(1)
            Assertions.assertThat(response!!.status).isEqualTo("needs_clarification")
            Assertions.assertThat<String?>(response.missingFields).containsExactly("image")
            Assertions.assertThat<SearchEngineSearchResponse.Warning?>(response.warnings).singleElement().satisfies(
                ThrowingConsumer { warning: SearchEngineSearchResponse.Warning? ->
                    Assertions.assertThat(warning!!.code).isEqualTo("image_replacement_required")
                    Assertions.assertThat(warning.message).isEqualTo("차트정보를 인식할 수 없습니다. 다른 이미지를 첨부해 주세요.")
                })
            Assertions.assertThat<ChartSearchInputPattern?>(response.inputPattern).isNull()
            Assertions.assertThat<String?, Any?>(response.searchContext).isNull()
            Assertions.assertThat<String?, Any?>(response.resultSet).isNull()
        }
    }

    @ParameterizedTest
    @CsvSource("200", "400", "503")
    @kotlin.Throws(IOException::class)
    fun recordsHttpAttemptsWithBoundedUriAndStatus(status: Int) {
        val meters: SimpleMeterRegistry = SimpleMeterRegistry()
        val observations: ObservationRegistry = ObservationRegistry.create()
        observations.observationConfig().observationHandler(
            DefaultMeterObservationHandler(meters)
        )
        TestSearchEngineServer.start(SearchEngineClientTest.Handler { exchange: HttpExchange ->
            respond(
                exchange,
                status,
                "{\"status\":\"ok\"}"
            )
        }).use { server ->
            val client = SearchEngineClient(
                SearchEngineProperties(server.baseUrl(), 5, 5), JsonMapper.builder().build(), observations
            )
            if (status == 200) client.search(request(), imageContent())
            else Assertions.assertThatThrownBy(ThrowingCallable { client.search(request(), imageContent()) })
                .isInstanceOf(
                    RuntimeException::class.java
                )
            val timer: Timer = meters.get("http.client.requests")
                .tag("uri", "/api/v1/searches").tag("status", status.toString()).timer()
            Assertions.assertThat(timer.count()).isEqualTo(1)
            Assertions.assertThat<Tag?>(timer.getId().getTags()).noneSatisfy(ThrowingConsumer { tag: Tag ->
                Assertions.assertThat(tag.getKey()).isIn("requestId", "userId", "image")
            })
        }
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun recordsConnectionFailureWithoutAnHttpResponse() {
        val meters: SimpleMeterRegistry = SimpleMeterRegistry()
        val observations: ObservationRegistry = ObservationRegistry.create()
        observations.observationConfig().observationHandler(DefaultMeterObservationHandler(meters))
        val client = SearchEngineClient(
            SearchEngineProperties("http://127.0.0.1:" + unusedLoopbackPort(), 1, 1),
            JsonMapper.builder().build(), observations
        )
        Assertions.assertThatThrownBy(ThrowingCallable { client.search(request(), imageContent()) }).isInstanceOf(
            RuntimeException::class.java
        )
        val timer: Timer = meters.get("http.client.requests").tag("uri", "/api/v1/searches").timer()
        Assertions.assertThat(timer.count()).isEqualTo(1)
        Assertions.assertThat(timer.getId().getTag("status")).doesNotMatch("[23]..")
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun searchShouldSendRequestAndImageMultipartParts() {
        val captured: AtomicReference<CapturedRequest?> = AtomicReference<CapturedRequest?>()
        TestSearchEngineServer.start(SearchEngineClientTest.Handler { exchange: HttpExchange ->
            captured.set(CapturedRequest.from(exchange))
            respond(
                exchange, 200, """{
  "status": "ok",
  "request_id": "100",
  "search_profile": "fixed_window",
  "query_source": "image",
  "query": null,
  "search_options": null,
  "warnings": [],
  "missing_fields": [],
  "results": []
}"""
            )
        }).use { server ->
            val client = client(server)
            val response = client.search(request(), imageContent())

            Assertions.assertThat(response!!.status).isEqualTo("ok")
            Assertions.assertThat(captured.get()!!.path).isEqualTo("/api/v1/searches")
            Assertions.assertThat(captured.get()!!.contentType).startsWith("multipart/form-data")
            Assertions.assertThat(captured.get()!!.body).contains("name=\"request\"")
            Assertions.assertThat(captured.get()!!.body).contains("Content-Type: application/json")
            Assertions.assertThat(captured.get()!!.body).contains("\"request_id\":\"100\"")
            Assertions.assertThat(captured.get()!!.body).contains("name=\"image\"; filename=\"chart.png\"")
            Assertions.assertThat(captured.get()!!.body).contains("Content-Type: image/png")
        }
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun inputPatternShouldSendRequestAndImageMultipartParts() {
        val captured: AtomicReference<CapturedRequest?> = AtomicReference<CapturedRequest?>()
        TestSearchEngineServer.start(SearchEngineClientTest.Handler { exchange: HttpExchange ->
            captured.set(CapturedRequest.from(exchange))
            respond(
                exchange, 200, """{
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
}"""
            )
        }).use { server ->
            val client = client(server)
            val response = client.inputPattern(
                SearchEngineSearchRequest.from(request()),
                "chart.png",
                imageContent()
            )

            Assertions.assertThat(response!!.inputPattern!!.symbol).isNull()
            Assertions.assertThat(response.inputPattern.timeframe).isNull()
            Assertions.assertThat<ChartSearchSourceChart?>(response.inputPattern.sourceChart).isEqualTo(sourceChart())
            Assertions.assertThat(response.inputPattern.sourceChart!!.productForm).isEqualTo("cash")
            Assertions.assertThat<String?, Any?>(response.searchContext)
                .containsEntry("featureVersion", "chart-window-v1")
            Assertions.assertThat(response.effectiveSearchOptions!!.topK).isEqualTo(20)
            Assertions.assertThat(response.effectiveSearchOptionsHash).isEqualTo("effective-options-hash")
            Assertions.assertThat(captured.get()!!.path).isEqualTo("/api/v1/searches/input-pattern")
            Assertions.assertThat(captured.get()!!.body).contains("\"account_tier\":\"FREE\"")
            Assertions.assertThat(captured.get()!!.idempotencyKey)
                .isEqualTo("chart-search:100:input-pattern")
            Assertions.assertThat(captured.get()!!.contentType).startsWith("multipart/form-data")
            Assertions.assertThat(captured.get()!!.body).contains("name=\"request\"")
            Assertions.assertThat(captured.get()!!.body).contains("name=\"image\"; filename=\"chart.png\"")
        }
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun resultsShouldSendInputPatternAndSearchContextJsonBody() {
        val captured: AtomicReference<CapturedRequest?> = AtomicReference<CapturedRequest?>()
        TestSearchEngineServer.start(SearchEngineClientTest.Handler { exchange: HttpExchange ->
            captured.set(CapturedRequest.from(exchange))
            respond(
                exchange, 200, """{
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
}"""
            )
        }).use { server ->
            val client = client(server)
            val response = client.results(preparedResultsRequest())

            Assertions.assertThat<String?, Any?>(response!!.resultSet).containsEntry("resultCount", 0)
            Assertions.assertThat(captured.get()!!.path).isEqualTo("/api/v1/searches/results")
            Assertions.assertThat(captured.get()!!.body).contains("\"account_tier\":\"PAID\"")
            Assertions.assertThat(captured.get()!!.idempotencyKey).isEqualTo("chart-search:100:results")
            Assertions.assertThat(captured.get()!!.contentType).startsWith("application/json")
            Assertions.assertThat(captured.get()!!.body).contains("\"request_id\":\"100\"")
            Assertions.assertThat(captured.get()!!.body).contains("\"symbol\":\"BTCUSDT\"")
            Assertions.assertThat(captured.get()!!.body).contains("\"input_pattern\"")
            Assertions.assertThat(captured.get()!!.body).contains("\"sourceChart\"")
            Assertions.assertThat(captured.get()!!.body).contains("\"exchange\":\"KRX\"")
            Assertions.assertThat(captured.get()!!.body)
                .contains("\"search_context\":{\"featureVersion\":\"chart-window-v1\",\"sourceChart\"")
            Assertions.assertThat(captured.get()!!.body).contains("\"symbol\":null")
            Assertions.assertThat(captured.get()!!.body).contains("\"start_time\":\"2025-08-06T15:00:00Z\"")
            Assertions.assertThat(captured.get()!!.body).contains("\"start_time\":\"2025-08-07T00:00:00+09:00\"")
            Assertions.assertThat(captured.get()!!.body).contains("\"visibleTimeTicks\":[\"25/08/07\",\"08/06\"]")
            Assertions.assertThat(captured.get()!!.body).contains("\"search_options\"")
        }
    }

    @ParameterizedTest
    @CsvSource(
        "400, INVALID_REQUEST, Search engine rejected the request.",
        "422, INVALID_REQUEST, Search engine rejected the request.",
        "404, UNKNOWN_SEARCH_ERROR, Search engine request failed.",
        "500, SEARCH_ENGINE_UNAVAILABLE, Search engine returned a server error.",
        "503, SEARCH_ENGINE_UNAVAILABLE, Search engine returned a server error."
    )
    @kotlin.Throws(IOException::class)
    fun searchShouldPreserveHttpErrorMapping(
        statusCode: Int,
        expectedErrorCode: ChartSearchErrorCode?,
        expectedDiagnosticMessage: String?
    ) {
        TestSearchEngineServer.start(SearchEngineClientTest.Handler { exchange: HttpExchange ->
            respond(
                exchange, statusCode, """{"detail":[{"type":"missing","loc":["body","request"],"msg":"Field required","input":null}]}"""
            )
        }).use { server ->
            val client = client(server)
            Assertions.assertThatThrownBy(ThrowingCallable { client.search(request(), imageContent()) })
                .isInstanceOf(SearchEngineRequestException::class.java)
                .hasMessage(expectedDiagnosticMessage)
                .extracting("errorCode")
                .isEqualTo(expectedErrorCode)
        }
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun progressiveRequestShouldRetryRequestInProgressWithTheSameKey() {
        val attempts: AtomicInteger = AtomicInteger()
        val idempotencyKeys: MutableList<String> = ArrayList<String>()
        TestSearchEngineServer.start(SearchEngineClientTest.Handler { exchange: HttpExchange ->
            idempotencyKeys.add(exchange.getRequestHeaders().getFirst("Idempotency-Key"))
            if (attempts.incrementAndGet() == 1) {
                exchange.getResponseHeaders().set("Retry-After", "0")
                respond(
                    exchange, 409, """{"status":"error","error":{"code":"REQUEST_IN_PROGRESS","message":"running"}}"""
                )
                return@Handler
            }
            respond(
                exchange, 200, """{"status":"ok","request_id":"100","result_set":{"status":"succeeded","resultCount":0,"results":[]},"warnings":[],"missing_fields":[]}"""
            )
        }).use { server ->
            val response = client(server).results(preparedResultsRequest())
            Assertions.assertThat(response!!.status).isEqualTo("ok")
            Assertions.assertThat(attempts).hasValue(2)
            Assertions.assertThat<String?>(idempotencyKeys).containsOnly("chart-search:100:results")
        }
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun progressiveRequestShouldFailAfterIdempotencyStoreRetryExhaustion() {
        val attempts: AtomicInteger = AtomicInteger()
        TestSearchEngineServer.start(SearchEngineClientTest.Handler { exchange: HttpExchange ->
            attempts.incrementAndGet()
            exchange.getResponseHeaders().set("Retry-After", "0")
            respond(
                exchange, 503, """{"status":"error","error":{"code":"IDEMPOTENCY_STORE_UNAVAILABLE","message":"down"}}"""
            )
        }).use { server ->
            Assertions.assertThatThrownBy(ThrowingCallable { client(server).results(preparedResultsRequest()) })
                .isInstanceOf(SearchEngineRequestException::class.java)
                .extracting("errorCode", "machineCode", "retryAfterSeconds")
                .containsExactly(
                    ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE,
                    "IDEMPOTENCY_STORE_UNAVAILABLE",
                    0L
                )
            Assertions.assertThat(attempts).hasValue(3)
        }
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun progressiveRequestShouldMapInvalidIdempotencyKeyWithoutRetry() {
        val attempts: AtomicInteger = AtomicInteger()
        TestSearchEngineServer.start(SearchEngineClientTest.Handler { exchange: HttpExchange ->
            attempts.incrementAndGet()
            respond(
                exchange, 400, """{"status":"error","error":{"code":"INVALID_IDEMPOTENCY_KEY","message":"invalid"}}"""
            )
        }).use { server ->
            Assertions.assertThatThrownBy(ThrowingCallable { client(server).results(preparedResultsRequest()) })
                .isInstanceOf(SearchEngineRequestException::class.java)
                .extracting("errorCode", "machineCode")
                .containsExactly(
                    ChartSearchErrorCode.UNKNOWN_SEARCH_ERROR,
                    "INVALID_IDEMPOTENCY_KEY"
                )
            Assertions.assertThat(attempts).hasValue(1)
        }
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun progressiveRequestShouldMapExhaustedInProgressRetriesToTimeout() {
        val attempts: AtomicInteger = AtomicInteger()
        TestSearchEngineServer.start(SearchEngineClientTest.Handler { exchange: HttpExchange ->
            attempts.incrementAndGet()
            exchange.getResponseHeaders().set("Retry-After", "0")
            respond(
                exchange, 409, """{"status":"error","error":{"code":"REQUEST_IN_PROGRESS","message":"running"}}"""
            )
        }).use { server ->
            Assertions.assertThatThrownBy(ThrowingCallable { client(server).results(preparedResultsRequest()) })
                .isInstanceOf(SearchEngineRequestException::class.java)
                .extracting("errorCode", "machineCode")
                .containsExactly(
                    ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT,
                    "REQUEST_IN_PROGRESS"
                )
            Assertions.assertThat(attempts).hasValue(3)
        }
    }

    @Test
    fun resourceAccessTimeoutShouldUseTheTimeoutPublicCode() {
        val exception = SearchEngineRequestException.fromTransport(
            ResourceAccessException("timed out", SocketTimeoutException("read timed out"))
        ).orElseThrow()

        Assertions.assertThat(exception.errorCode()).isEqualTo("SEARCH_ENGINE_TIMEOUT")
    }

    @Test
    fun resourceAccessConnectTimeoutShouldUseTheUnavailablePublicCode() {
        val exception = SearchEngineRequestException.fromTransport(
            ResourceAccessException("timed out", SocketTimeoutException("Connect timed out"))
        ).orElseThrow()

        Assertions.assertThat(exception.errorCode()).isEqualTo("SEARCH_ENGINE_UNAVAILABLE")
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun inputPatternShouldMapConnectionRefusedToSearchEngineUnavailable() {
        val port = unusedLoopbackPort()
        val client = client("http://127.0.0.1:" + port, 1, 1)

        Assertions.assertThatThrownBy(ThrowingCallable {
            client.inputPattern(
                SearchEngineSearchRequest.from(request()),
                "chart.png",
                imageContent()
            )
        })
            .isInstanceOf(SearchEngineRequestException::class.java)
            .hasMessage("Search engine is unavailable.")
            .extracting("errorCode")
            .isEqualTo(ChartSearchErrorCode.SEARCH_ENGINE_UNAVAILABLE)
    }

    @Test
    @kotlin.Throws(IOException::class)
    fun searchShouldMapDelayedResponseBodyToSearchEngineTimeout() {
        TestSearchEngineServer.start(SearchEngineClientTest.Handler { exchange: HttpExchange ->
            exchange.getRequestBody().readAllBytes()
            respondAfterDelay(exchange, 200, "{}", 3000)
        }).use { server ->
            val client = client(server.baseUrl(), 1, 1)
            Assertions.assertThatThrownBy(ThrowingCallable { client.search(request(), imageContent()) })
                .isInstanceOf(SearchEngineRequestException::class.java)
                .hasMessage("Search engine request timed out.")
                .extracting("errorCode")
                .isEqualTo(ChartSearchErrorCode.SEARCH_ENGINE_TIMEOUT)
        }
    }

    private fun client(server: TestSearchEngineServer): SearchEngineClient { return client(server.baseUrl(), 5, 5) }

    private fun client(baseUrl: String?, connectTimeoutSeconds: Long, readTimeoutSeconds: Long): SearchEngineClient {
        return SearchEngineClient(
            SearchEngineProperties(baseUrl, connectTimeoutSeconds, readTimeoutSeconds),
            JsonMapper.builder()
                .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)
                .build(),
            ObservationRegistry.NOOP
        )
    }

    @kotlin.Throws(IOException::class)
    private fun unusedLoopbackPort(): Int {
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { socket ->
            return socket.getLocalPort()
        }
    }

    private fun preparedResultsRequest(): SearchEngineResultsRequest {
        return SearchEngineResultsRequest(
            "100",
            AccountTier.PAID,
            ChartSearchInputPattern(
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
            ChartSearchEffectiveOptions(
                "fixed_window",
                48,
                "l2",
                20,
                ChartSearchEffectiveOptions.Filters(
                    mutableListOf<String>(),
                    "ANY_TIMEFRAME",
                    "ANY_SYMBOL",
                    "ANY_ASSET_CLASS",
                    "ANY",
                    "ANY",
                    null,
                    null,
                    mutableListOf<String>(),
                    null,
                    null,
                    null,
                    null
                ),
                ChartSearchEffectiveOptions.RerankWeights(0.3, 0.3, 0.2, 0.15, 0.05)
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
            mutableListOf<String>("25/08/07", "08/06"),
            true
        )
    }

    private fun searchContext(): MutableMap<String, Any?> {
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

        val searchContext: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        searchContext.put("featureVersion", "chart-window-v1")
        searchContext.put("sourceChart", sourceChart)
        return searchContext
    }

    private fun request(): ChartSearchRequest {
        val user = UserAccount(
            "google-sub",
            "user@example.com",
            true,
            "nickname",
            "User",
            null,
            Instant.now()
        )
        ReflectionTestUtils.setField(user, "id", 1L)
        val thread = ChatThread(user, "thread")
        ReflectionTestUtils.setField(thread, "id", 10L)
        val userMessage = ChatMessage(thread, user, ChatMessageRole.USER, "find similar", null)
        ReflectionTestUtils.setField(userMessage, "id", 20L)
        val attachment = ChatAttachment(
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
        )
        ReflectionTestUtils.setField(attachment, "id", 30L)
        val request = ChartSearchRequest(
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
            java.util.Map.of<String, Any?>("searchProfile", "fixed_window")
        )
        ReflectionTestUtils.setField(request, "id", 100L)
        return request
    }

    private fun imageContent(): StoredChatAttachmentContent {
        return StoredChatAttachmentContent(
            ByteArrayResource("fake-image".toByteArray(StandardCharsets.UTF_8)),
            "image/png",
            10L
        )
    }

    @kotlin.jvm.JvmRecord
    private data class CapturedRequest(
        val path: String?,
        val contentType: String?,
        val idempotencyKey: String?,
        val body: String?
    ) {
        companion object {
            @kotlin.Throws(IOException::class)
            fun from(exchange: HttpExchange): CapturedRequest {
                return CapturedRequest(
                    exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    exchange.getRequestHeaders().getFirst("Idempotency-Key"),
                    String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1)
                )
            }
        }
    }

    private fun interface Handler {
        @kotlin.Throws(IOException::class)
        fun handle(exchange: HttpExchange)
    }

    private class TestSearchEngineServer(server: HttpServer) : AutoCloseable {
        private val server: HttpServer

        init { this.server = server }

        fun baseUrl(): String { return "http://127.0.0.1:" + server.getAddress().getPort() }

        override fun close() { server.stop(0) }

        companion object {
            @kotlin.Throws(IOException::class)
            fun start(handler: Handler): TestSearchEngineServer {
                val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
                server.createContext("/api/v1/searches", { exchange -> handler.handle(exchange) })
                server.createContext("/api/v1/searches/input-pattern", { exchange -> handler.handle(exchange) })
                server.createContext("/api/v1/searches/results", { exchange -> handler.handle(exchange) })
                server.start()
                return TestSearchEngineServer(server)
            }
        }
    }

    companion object {
        @kotlin.Throws(IOException::class)
        private fun respond(exchange: HttpExchange, statusCode: Int, body: String) {
            val response: ByteArray = body.toByteArray(StandardCharsets.UTF_8)
            exchange.getResponseHeaders().put("Content-Type", mutableListOf<String>("application/json"))
            exchange.sendResponseHeaders(statusCode, response.size.toLong())
            exchange.getResponseBody().write(response)
            exchange.close()
        }

        @kotlin.Throws(IOException::class)
        private fun respondAfterDelay(
            exchange: HttpExchange,
            statusCode: Int,
            body: String,
            delayMillis: Long
        ) {
            val response: ByteArray = body.toByteArray(StandardCharsets.UTF_8)
            exchange.getResponseHeaders().put("Content-Type", mutableListOf<String>("application/json"))
            exchange.sendResponseHeaders(statusCode, response.size.toLong())
            delay(delayMillis)
            exchange.getResponseBody().write(response)
            exchange.close()
        }

        @kotlin.Throws(IOException::class)
        private fun delay(millis: Long) {
            try { Thread.sleep(millis) } catch (exception: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Test server delay was interrupted.", exception)
            }
        }
    }
}
