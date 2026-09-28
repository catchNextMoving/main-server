package wcwdfu.weasel.market.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.autoconfigure.servlet.TomcatServletWebServerAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.DispatcherServletAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.MethodParameter;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.json.JsonMapper;
import wcwdfu.weasel.market.api.response.MarketCandleDataResponse;
import wcwdfu.weasel.market.api.response.MarketCandleResponse;
import wcwdfu.weasel.market.service.MarketDataQueryService;
import wcwdfu.weasel.search.api.ChartSearchController;
import wcwdfu.weasel.search.service.ChartSearchQueryService;
import wcwdfu.weasel.search.service.ChartSearchStreamService;
import wcwdfu.weasel.search.service.SearchEngineAvailabilityService;
import wcwdfu.weasel.user.account.service.UserAccountService;

// A real HTTP connector is required: MockMvc cannot exercise Tomcat compression.
// Load the shipped settings explicitly because test application.properties shadows the main file.
@Tag("medium")
@SpringBootTest(classes = MarketCandleCompressionTest.WebConfiguration.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {"server.address=127.0.0.1", "spring.main.banner-mode=off"})
@ActiveProfiles("compression-test")
@TestPropertySource(locations = "file:src/main/resources/application.properties")
class MarketCandleCompressionTest {

    private static final String LISTING_ID = "binance-spot-btcusdt";
    private static final long START_TIME = 1_767_225_600L;

    @LocalServerPort
    private int port;
    @Autowired
    private MarketDataQueryService queryService;
    @Autowired
    private ChartSearchStreamService streamService;
    @Autowired
    private JsonMapper mapper;

    @ParameterizedTest
    @ValueSource(ints = {380, 1_000, 5_000})
    void bothCandleEndpointsShouldSendEquivalentGzipAndIdentityJson(int count) throws Exception {
        MarketCandleResponse expected = stubCandles(count);

        try (HttpClient client = client()) {
            for (String path : candlePaths(count)) {
                HttpResponse<byte[]> identity = send(client, path, "identity");
                assertThat(identity.statusCode()).isEqualTo(200);
                assertThat(identity.headers().firstValue("Content-Encoding")).isEmpty();
                assertVaryAcceptEncoding(identity);
                assertThat(mapper.readValue(identity.body(), MarketCandleResponse.class)).isEqualTo(expected);

                for (String encoding : List.of("gzip", "gzip, deflate, br", "br, gzip;q=0.5")) {
                    HttpResponse<byte[]> gzip = send(client, path, encoding);
                    assertThat(gzip.statusCode()).isEqualTo(200);
                    assertThat(gzip.headers().firstValue("Content-Type")).hasValue("application/json");
                    assertThat(gzip.headers().firstValue("Content-Encoding")).hasValue("gzip");
                    assertVaryAcceptEncoding(gzip);
                    assertThat(gzip.body().length).isLessThan(identity.body().length);
                    assertThat(decodedBody(gzip)).isEqualTo(identity.body());
                }
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "identity", "br", "gzip;q=0", "br, gzip;q=0, identity;q=1"})
    void clientsThatDoNotAcceptGzipShouldReceivePlainJson(String acceptEncoding) throws Exception {
        MarketCandleResponse expected = stubCandles(380);

        try (HttpClient client = client()) {
            for (String path : candlePaths(380)) {
                HttpResponse<byte[]> response = send(client, path, acceptEncoding);
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(response.headers().firstValue("Content-Encoding")).isEmpty();
                assertThat(mapper.readValue(response.body(), MarketCandleResponse.class)).isEqualTo(expected);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1})
    void smallCandleResponsesShouldRemainReadableWithOrWithoutCompression(int count) throws Exception {
        MarketCandleResponse expected = stubCandles(count);
        try (HttpClient client = client()) {
            for (String path : candlePaths(count)) {
                HttpResponse<byte[]> identity = send(client, path, "identity");
                HttpResponse<byte[]> negotiated = send(client, path, "gzip");
                assertThat(identity.statusCode()).isEqualTo(200);
                assertThat(negotiated.statusCode()).isEqualTo(200);
                assertThat(identity.headers().firstValue("Content-Encoding")).isEmpty();
                assertThat(mapper.readValue(identity.body(), MarketCandleResponse.class)).isEqualTo(expected);
                // Tomcat may compress short JSON when Content-Length is not predetermined.
                assertThat(decodedBody(negotiated)).isEqualTo(identity.body());
            }
        }
    }

    @Test
    void sseShouldDeliverAnEventBeforeCompletionWithoutCompression() throws Exception {
        SseEmitter emitter = new SseEmitter(10_000L);
        String payload = "x".repeat(4_096);
        emitter.send(SseEmitter.event().name("ready").data(payload));
        when(streamService.subscribe("compression-test", 1L, null)).thenReturn(emitter);

        try (HttpClient client = client()) {
            HttpRequest request = request("/api/v1/chart-search/stream?threadId=1", "gzip")
                .header("Accept", "text/event-stream").build();
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream body = response.body()) {
                assertThat(response.statusCode()).isEqualTo(200);
                assertThat(response.headers().firstValue("Content-Encoding")).isEmpty();
                assertThat(response.headers().firstValue("Content-Type").orElseThrow())
                    .startsWith("text/event-stream");
                assertThat(response.headers().firstValue("Cache-Control")).hasValue("no-cache, no-transform");
                assertThat(response.headers().firstValue("X-Accel-Buffering")).hasValue("no");
                byte[] event = ("event:ready\ndata:" + payload + "\n\n").getBytes(java.nio.charset.StandardCharsets.UTF_8);
                CompletableFuture<byte[]> received = CompletableFuture.supplyAsync(() -> {
                    try {
                        return body.readNBytes(event.length);
                    } catch (java.io.IOException exception) {
                        throw new java.io.UncheckedIOException(exception);
                    }
                });
                assertThat(received.get(5, TimeUnit.SECONDS)).isEqualTo(event);
            } finally {
                emitter.complete();
            }
        }
    }

    private HttpClient client() {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();
    }

    private HttpRequest.Builder request(String path, String acceptEncoding) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
            .timeout(Duration.ofSeconds(10));
        if (!acceptEncoding.isEmpty()) builder.header("Accept-Encoding", acceptEncoding);
        return builder;
    }

    private HttpResponse<byte[]> send(HttpClient client, String path, String acceptEncoding) throws Exception {
        return client.send(request(path, acceptEncoding).build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private void assertVaryAcceptEncoding(HttpResponse<?> response) {
        assertThat(String.join(",", response.headers().allValues("Vary")).toLowerCase(java.util.Locale.ROOT))
            .contains("accept-encoding");
    }

    private byte[] decodedBody(HttpResponse<byte[]> response) throws java.io.IOException {
        String encoding = response.headers().firstValue("Content-Encoding").orElse("identity");
        if (encoding.equals("identity")) return response.body();
        assertThat(encoding).isEqualTo("gzip");
        try (GZIPInputStream decoded = new GZIPInputStream(new ByteArrayInputStream(response.body()))) {
            return decoded.readAllBytes();
        }
    }

    private MarketCandleResponse stubCandles(int count) {
        MarketCandleResponse response = candles(count);
        when(queryService.candles(LISTING_ID, "5m", START_TIME, endTime(count))).thenReturn(response);
        when(queryService.latestCandles(LISTING_ID, "5m", Math.max(1, count), null)).thenReturn(response);
        return response;
    }

    private List<String> candlePaths(int count) {
        return List.of(
            "/api/v1/market/candles?listingId=" + LISTING_ID + "&timeframe=5m&startTime=" + START_TIME
                + "&endTime=" + endTime(count),
            "/api/v1/market/candles/latest?listingId=" + LISTING_ID + "&timeframe=5m&limit=" + Math.max(1, count)
        );
    }

    private long endTime(int count) {
        return START_TIME + Math.max(0, count - 1) * 300L;
    }

    private MarketCandleResponse candles(int count) {
        return new MarketCandleResponse(LISTING_ID, "crypto", "BINANCE", "spot_pair",
            "spot", "BTCUSDT", "binance", "5m", IntStream.range(0, count)
                .mapToObj(index -> new MarketCandleDataResponse(START_TIME + index * 300L,
                    new BigDecimal("93500.12345678").add(BigDecimal.valueOf(index)),
                    new BigDecimal("94210.55000000"), new BigDecimal("92840.31000000"),
                    new BigDecimal("93980.44000000"), new BigDecimal("18234.42000000")))
                .toList());
    }

    @Configuration(proxyBeanMethods = false)
    @ImportAutoConfiguration({TomcatServletWebServerAutoConfiguration.class,
        DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class,
        JacksonAutoConfiguration.class, HttpMessageConvertersAutoConfiguration.class})
    @Import({MarketController.class, ChartSearchController.class})
    static class WebConfiguration implements WebMvcConfigurer {

        @Bean
        MarketDataQueryService marketDataQueryService() {
            return mock(MarketDataQueryService.class);
        }

        @Bean
        ChartSearchQueryService chartSearchQueryService() {
            return mock(ChartSearchQueryService.class);
        }

        @Bean
        ChartSearchStreamService chartSearchStreamService() {
            return mock(ChartSearchStreamService.class);
        }

        @Bean
        UserAccountService userAccountService() {
            return mock(UserAccountService.class);
        }

        @Bean
        SearchEngineAvailabilityService searchEngineAvailabilityService() {
            return mock(SearchEngineAvailabilityService.class);
        }

        // Exercise the real SSE controller without OAuth, Redis sessions, or external infrastructure.
        @Override
        public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
            resolvers.add(new HandlerMethodArgumentResolver() {
                @Override
                public boolean supportsParameter(MethodParameter parameter) {
                    return parameter.getParameterType() == OAuth2User.class;
                }

                @Override
                public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer container,
                    NativeWebRequest request, WebDataBinderFactory binderFactory) {
                    return new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")),
                        Map.of("sub", "compression-test"), "sub");
                }
            });
        }
    }
}
