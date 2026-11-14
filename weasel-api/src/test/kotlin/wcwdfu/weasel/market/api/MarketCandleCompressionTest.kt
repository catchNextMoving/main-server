package wcwdfu.weasel.market.api

import kotlin.math.max
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.autoconfigure.ImportAutoConfiguration
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Import
import org.springframework.core.MethodParameter
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import tools.jackson.databind.json.JsonMapper
import wcwdfu.weasel.market.api.MarketCandleCompressionTest.WebConfiguration
import wcwdfu.weasel.market.api.response.MarketCandleDataResponse
import wcwdfu.weasel.market.api.response.MarketCandleResponse
import wcwdfu.weasel.market.service.MarketDataQueryService
import wcwdfu.weasel.search.api.ChartSearchController
import wcwdfu.weasel.search.service.ChartSearchQueryService
import wcwdfu.weasel.search.service.ChartSearchStreamService
import wcwdfu.weasel.search.service.SearchEngineAvailabilityService
import wcwdfu.weasel.user.account.service.UserAccountService
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.UncheckedIOException
import java.math.BigDecimal
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.function.IntFunction
import java.util.function.Supplier
import java.util.stream.IntStream
import java.util.zip.GZIPInputStream

// A real HTTP connector is required: MockMvc cannot exercise Tomcat compression.
// Load the shipped settings explicitly because test application.properties shadows the main file.
@Tag("medium")
@SpringBootTest(
    classes = [WebConfiguration::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["server.address=127.0.0.1", "spring.main.banner-mode=off"]
)
@ActiveProfiles("compression-test")
@TestPropertySource(locations = ["file:src/main/resources/application.properties"])
class MarketCandleCompressionTest {
    @LocalServerPort
    private val port = 0

    @Autowired
    private lateinit var queryService: MarketDataQueryService

    @Autowired
    private lateinit var streamService: ChartSearchStreamService

    @Autowired
    private lateinit var mapper: JsonMapper

    @ParameterizedTest
    @ValueSource(ints = [380, 1000, 5000])
    @kotlin.Throws(Exception::class)
    fun bothCandleEndpointsShouldSendEquivalentGzipAndIdentityJson(count: Int) {
        val expected = stubCandles(count)

        client().use { client ->
            for (path in candlePaths(count)) {
                val identity = send(client, path, "identity")
                Assertions.assertThat(identity.statusCode()).isEqualTo(200)
                Assertions.assertThat<String?>(identity.headers().firstValue("Content-Encoding")).isEmpty()
                assertVaryAcceptEncoding(identity)
                Assertions.assertThat<MarketCandleResponse?>(
                    mapper.readValue<MarketCandleResponse?>(
                        identity.body(),
                        MarketCandleResponse::class.java
                    )
                ).isEqualTo(expected)

                for (encoding in mutableListOf<String>("gzip", "gzip, deflate, br", "br, gzip;q=0.5")) {
                    val gzip = send(client, path, encoding)
                    Assertions.assertThat(gzip.statusCode()).isEqualTo(200)
                    Assertions.assertThat<String?>(gzip.headers().firstValue("Content-Type"))
                        .hasValue("application/json")
                    Assertions.assertThat<String?>(gzip.headers().firstValue("Content-Encoding")).hasValue("gzip")
                    assertVaryAcceptEncoding(gzip)
                    Assertions.assertThat(gzip.body()!!.size).isLessThan(identity.body()!!.size)
                    Assertions.assertThat(decodedBody(gzip)).isEqualTo(identity.body())
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "identity", "br", "gzip;q=0", "br, gzip;q=0, identity;q=1"])
    @kotlin.Throws(
        Exception::class
    )
    fun clientsThatDoNotAcceptGzipShouldReceivePlainJson(acceptEncoding: String) {
        val expected = stubCandles(380)

        client().use { client ->
            for (path in candlePaths(380)) {
                val response = send(client, path, acceptEncoding)
                Assertions.assertThat(response.statusCode()).isEqualTo(200)
                Assertions.assertThat<String?>(response.headers().firstValue("Content-Encoding")).isEmpty()
                Assertions.assertThat<MarketCandleResponse?>(
                    mapper.readValue<MarketCandleResponse?>(
                        response.body(),
                        MarketCandleResponse::class.java
                    )
                ).isEqualTo(expected)
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 1])
    @kotlin.Throws(Exception::class)
    fun smallCandleResponsesShouldRemainReadableWithOrWithoutCompression(count: Int) {
        val expected = stubCandles(count)
        client().use { client ->
            for (path in candlePaths(count)) {
                val identity = send(client, path, "identity")
                val negotiated = send(client, path, "gzip")
                Assertions.assertThat(identity.statusCode()).isEqualTo(200)
                Assertions.assertThat(negotiated.statusCode()).isEqualTo(200)
                Assertions.assertThat<String?>(identity.headers().firstValue("Content-Encoding")).isEmpty()
                Assertions.assertThat<MarketCandleResponse?>(
                    mapper.readValue<MarketCandleResponse?>(
                        identity.body(),
                        MarketCandleResponse::class.java
                    )
                ).isEqualTo(expected)
                // Tomcat may compress short JSON when Content-Length is not predetermined.
                Assertions.assertThat(decodedBody(negotiated)).isEqualTo(identity.body())
            }
        }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun sseShouldDeliverAnEventBeforeCompletionWithoutCompression() {
        val emitter = SseEmitter(10000L)
        val payload: String = "x".repeat(4096)
        emitter.send(SseEmitter.event().name("ready").data(payload))
        org.mockito.kotlin.whenever(streamService.subscribe("compression-test", 1L, null)).thenReturn(emitter)

        client().use { client ->
            val request = request("/api/v1/chart-search/stream?threadId=1", "gzip")
                .header("Accept", "text/event-stream").build()
            val response: HttpResponse<InputStream> =
                client.send<InputStream?>(request, HttpResponse.BodyHandlers.ofInputStream())
            try {
                response.body().use { body ->
                    Assertions.assertThat(response.statusCode()).isEqualTo(200)
                    Assertions.assertThat<String?>(response.headers().firstValue("Content-Encoding")).isEmpty()
                    Assertions.assertThat(response.headers().firstValue("Content-Type").orElseThrow())
                        .startsWith("text/event-stream")
                    Assertions.assertThat<String?>(response.headers().firstValue("Cache-Control"))
                        .hasValue("no-cache, no-transform")
                    Assertions.assertThat<String?>(response.headers().firstValue("X-Accel-Buffering")).hasValue("no")
                    val event: ByteArray = ("event:ready\ndata:" + payload + "\n\n").toByteArray(StandardCharsets.UTF_8)
                    val received = CompletableFuture.supplyAsync<ByteArray?>(Supplier {
                        try { return@Supplier body.readNBytes(event.size) } catch (exception: IOException) {
                            throw UncheckedIOException(exception)
                        }
                    })
                    Assertions.assertThat(received.get(5, TimeUnit.SECONDS)).isEqualTo(event)
                }
            } finally {
                emitter.complete()
            }
        }
    }

    private fun client(): HttpClient {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build()
    }

    private fun request(path: String?, acceptEncoding: String): HttpRequest.Builder {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(Duration.ofSeconds(10))
        if (!acceptEncoding.isEmpty()) builder.header("Accept-Encoding", acceptEncoding)
        return builder
    }

    @kotlin.Throws(Exception::class)
    private fun send(client: HttpClient, path: String?, acceptEncoding: String): HttpResponse<ByteArray?> {
        return client.send<ByteArray?>(request(path, acceptEncoding).build(), HttpResponse.BodyHandlers.ofByteArray())
    }

    private fun assertVaryAcceptEncoding(response: HttpResponse<*>) {
        Assertions.assertThat(java.lang.String.join(",", response.headers().allValues("Vary")).lowercase())
            .contains("accept-encoding")
    }

    @kotlin.Throws(IOException::class)
    private fun decodedBody(response: HttpResponse<ByteArray?>): ByteArray? {
        val encoding = response.headers().firstValue("Content-Encoding").orElse("identity")
        if (encoding == "identity") return response.body()
        Assertions.assertThat(encoding).isEqualTo("gzip")
        GZIPInputStream(ByteArrayInputStream(response.body())).use { decoded ->
            return decoded.readAllBytes()
        }
    }

    private fun stubCandles(count: Int): MarketCandleResponse {
        val response = candles(count)
        org.mockito.kotlin.whenever(queryService.candles(LISTING_ID, "5m", START_TIME, endTime(count)))
            .thenReturn(response)
        org.mockito.kotlin.whenever(queryService.latestCandles(LISTING_ID, "5m", max(1, count), null))
            .thenReturn(response)
        return response
    }

    private fun candlePaths(count: Int): MutableList<kotlin.String> {
        return java.util.List.of<kotlin.String>(
            ("/api/v1/market/candles?listingId=" + LISTING_ID + "&timeframe=5m&startTime=" + START_TIME
                    + "&endTime=" + endTime(count)),
            "/api/v1/market/candles/latest?listingId=" + LISTING_ID + "&timeframe=5m&limit=" + max(1, count)
        )
    }

    private fun endTime(count: Int): Long { return START_TIME + max(0, count - 1) * 300L }

    private fun candles(count: Int): MarketCandleResponse {
        return MarketCandleResponse(
            LISTING_ID, "crypto", "BINANCE", "spot_pair",
            "spot", "BTCUSDT", "binance", "5m", IntStream.range(0, count)
                .mapToObj<MarketCandleDataResponse?>(IntFunction { index: Int ->
                    MarketCandleDataResponse(
                        START_TIME + index * 300L,
                        BigDecimal("93500.12345678").add(BigDecimal.valueOf(index.toLong())),
                        BigDecimal("94210.55000000"), BigDecimal("92840.31000000"),
                        BigDecimal("93980.44000000"), BigDecimal("18234.42000000")
                    )
                })
                .toList()
        )
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration(
        TomcatServletWebServerAutoConfiguration::class,
        DispatcherServletAutoConfiguration::class,
        WebMvcAutoConfiguration::class,
        JacksonAutoConfiguration::class,
        HttpMessageConvertersAutoConfiguration::class
    )
    @Import(MarketController::class, ChartSearchController::class)
    class WebConfiguration : WebMvcConfigurer {
        @Bean
        fun marketDataQueryService(): MarketDataQueryService? {
            return Mockito.mock<MarketDataQueryService>(MarketDataQueryService::class.java)
        }

        @Bean
        fun chartSearchQueryService(): ChartSearchQueryService? {
            return Mockito.mock<ChartSearchQueryService>(ChartSearchQueryService::class.java)
        }

        @Bean
        fun chartSearchStreamService(): ChartSearchStreamService? {
            return Mockito.mock<ChartSearchStreamService>(ChartSearchStreamService::class.java)
        }

        @Bean
        fun userAccountService(): UserAccountService? {
            return Mockito.mock<UserAccountService>(UserAccountService::class.java)
        }

        @Bean
        fun searchEngineAvailabilityService(): SearchEngineAvailabilityService? {
            return Mockito.mock<SearchEngineAvailabilityService>(SearchEngineAvailabilityService::class.java)
        }

        // Exercise the real SSE controller without OAuth, Redis sessions, or external infrastructure.
        override fun addArgumentResolvers(resolvers: MutableList<HandlerMethodArgumentResolver>) {
            resolvers.add(object : HandlerMethodArgumentResolver {
                override fun supportsParameter(parameter: MethodParameter): Boolean {
                    return parameter.getParameterType() == OAuth2User::class.java
                }

                override fun resolveArgument(
                    parameter: MethodParameter, container: ModelAndViewContainer?,
                    request: NativeWebRequest, binderFactory: WebDataBinderFactory?
                ): Any? {
                    return DefaultOAuth2User(
                        java.util.List.of<SimpleGrantedAuthority>(SimpleGrantedAuthority("ROLE_USER")),
                        java.util.Map.of<kotlin.String, Any?>("sub", "compression-test"), "sub"
                    )
                }
            })
        }
    }

    companion object {
        private const val LISTING_ID = "binance-spot-btcusdt"
        private const val START_TIME = 1767225600L
    }
}
