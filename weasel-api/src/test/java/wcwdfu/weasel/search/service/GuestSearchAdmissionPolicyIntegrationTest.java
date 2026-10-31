package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import com.sun.net.httpserver.HttpServer;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import io.micrometer.observation.ObservationRegistry;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;
import wcwdfu.weasel.chat.api.ChatApiExceptionHandler;
import wcwdfu.weasel.search.api.GuestChartSearchController;
import wcwdfu.weasel.search.config.SearchEngineProperties;
import wcwdfu.weasel.search.infra.SearchEngineClient;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.config.GuestSearchProperties;

@Tag("medium")
class GuestSearchAdmissionPolicyIntegrationTest {
    private static LettuceConnectionFactory factory;
    private static StringRedisTemplate redis;
    private GuestSearchAdmissionPolicy first;
    private GuestSearchAdmissionPolicy second;
    private GuestSearchProperties properties;
    private final Set<String> ownKeys = new HashSet<>();

    @BeforeAll
    static void connect() {
        var configuration = new RedisStandaloneConfiguration(environment("TEST_REDIS_HOST", "localhost"),
            Integer.parseInt(environment("TEST_REDIS_PORT", "6379")));
        configuration.setDatabase(Integer.parseInt(environment("TEST_REDIS_DATABASE", "15")));
        String password = environment("TEST_REDIS_PASSWORD", "");
        if (!password.isBlank()) configuration.setPassword(password);
        factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        factory.start();
        redis = new StringRedisTemplate(factory);
    }

    @BeforeEach
    void setUp() {
        setUpCapacity(2);
    }

    private void setUpCapacity(int capacity) {
        properties = new GuestSearchProperties(10, 10, 3600, capacity, 120,
            "weasel:test:guest:" + UUID.randomUUID(), "", false, 8388608, 16000000);
        first = new GuestSearchAdmissionPolicy(redis, properties);
        second = new GuestSearchAdmissionPolicy(redis, properties);
    }

    @AfterEach
    void cleanOwnKeys() { redis.delete(ownKeys); }

    @AfterAll
    static void disconnect() { if (factory != null) factory.destroy(); }

    @Test
    void allowsTenThenBlocksTheEleventhAcrossServiceInstancesAndExpiresIdleHistory() {
        var identity = identity("cookie", "ip");
        for (int index = 0; index < 10; index++) first.finish(first.acquire(identity), false);
        assertLimited(() -> second.acquire(identity), "GUEST_SEARCH_RATE_LIMIT_EXCEEDED");
        for (String key : first.keys(identity).subList(0, 2)) {
            assertThat(redis.opsForZSet().zCard(key)).isEqualTo(10);
            assertThat(redis.getExpire(key)).isBetween(1L, 3600L);
        }
        assertThat(redis.hasKey(first.keys(identity).get(2))).isFalse();
    }

    @Test
    void cookieChangesDoNotBypassIpQuotaAndIpChangesDoNotBypassCookieQuota() {
        for (int index = 0; index < 10; index++) first.finish(first.acquire(identity("cookie-" + index, "shared-ip")), false);
        assertLimited(() -> second.acquire(identity("new-cookie", "shared-ip")), "GUEST_SEARCH_RATE_LIMIT_EXCEEDED");
        for (int index = 0; index < 10; index++) first.finish(first.acquire(identity("stable-cookie", "ip-" + index)), false);
        assertLimited(() -> second.acquire(identity("stable-cookie", "new-ip")), "GUEST_SEARCH_RATE_LIMIT_EXCEEDED");
    }

    @Test
    void removesExpiredRequestsFromTheRollingWindow() {
        var identity = identity("cookie", "ip");
        for (int index = 0; index < 10; index++) first.finish(first.acquire(identity), false);
        for (String key : first.keys(identity).subList(0, 2)) {
            for (String id : redis.opsForZSet().range(key, 0, -1)) redis.opsForZSet().add(key, id, 0);
        }
        var permit = second.acquire(identity);
        assertThat(redis.opsForZSet().zCard(first.keys(identity).getFirst())).isEqualTo(1);
        second.finish(permit, false);
    }

    @Test
    void rejectsOverlappingSearchWithoutChargingAndRefundIsIdempotent() {
        var identity = identity("cookie", "ip");
        var original = first.acquire(identity);
        assertLimited(() -> second.acquire(identity), "GUEST_SEARCH_ALREADY_RUNNING");
        assertThat(redis.opsForZSet().zCard(first.keys(identity).getFirst())).isEqualTo(1);
        first.finish(original, true);
        var replacement = second.acquire(identity);
        first.finish(original, true);
        assertThat(redis.opsForValue().get(first.keys(identity).get(2))).isEqualTo(replacement.requestId());
        assertThat(redis.opsForZSet().zCard(first.keys(identity).getFirst())).isEqualTo(1);
        second.finish(replacement, false);
    }

    @Test
    void capacityRejectionDoesNotChargeEitherQuota() {
        first.acquire(identity("a", "ip-a"));
        second.acquire(identity("b", "ip-b"));
        var third = identity("c", "ip-c");
        assertLimited(() -> first.acquire(third), "SEARCH_CAPACITY_EXCEEDED");
        assertThat(redis.hasKey(first.keys(third).getFirst())).isFalse();
        assertThat(redis.hasKey(first.keys(third).get(1))).isFalse();
    }

    @Test
    void parallelAdmissionsNeverExceedGlobalCapacity() throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        List<GuestSearchIdentity.Identity> identities = new ArrayList<>();
        for (int index = 0; index < 16; index++) identities.add(identity("cookie-" + index, "ip-" + index));
        try (var executor = Executors.newFixedThreadPool(16)) {
            List<Future<Boolean>> tasks = new ArrayList<>();
            for (int index = 0; index < 16; index++) {
                var registry = index % 2 == 0 ? first : second;
                var identity = identities.get(index);
                tasks.add(executor.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        registry.acquire(identity);
                        return true;
                    } catch (ChatApiException exception) {
                        assertThat(exception.getCode()).isEqualTo("SEARCH_CAPACITY_EXCEEDED");
                        return false;
                    }
                }));
            }
            start.countDown();
            int accepted = 0;
            for (var task : tasks) if (task.get(15, TimeUnit.SECONDS)) accepted++;
            assertThat(accepted).isEqualTo(2);
        }
    }

    @Test
    void expiredGlobalLeasesDoNotBlockNewWork() {
        var a = first.acquire(identity("a", "ip-a"));
        var b = second.acquire(identity("b", "ip-b"));
        String global = first.keys(a.identity()).get(3);
        redis.opsForZSet().add(global, a.requestId(), 0);
        redis.opsForZSet().add(global, b.requestId(), 0);
        assertThat(first.acquire(identity("c", "ip-c"))).isNotNull();
    }

    @Test
    void concurrentCookieRotationCannotExceedTenIpReservations() throws Exception {
        setUpCapacity(32);
        CountDownLatch start = new CountDownLatch(1);
        List<GuestSearchIdentity.Identity> identities = new ArrayList<>();
        for (int index = 0; index < 16; index++) identities.add(identity("cookie-" + index, "shared-ip"));
        try (var executor = Executors.newFixedThreadPool(16)) {
            List<Future<Boolean>> tasks = new ArrayList<>();
            for (var identity : identities) tasks.add(executor.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                try {
                    first.acquire(identity);
                    return true;
                } catch (ChatApiException exception) {
                    assertThat(exception.getCode()).isEqualTo("GUEST_SEARCH_RATE_LIMIT_EXCEEDED");
                    return false;
                }
            }));
            start.countDown();
            int accepted = 0;
            for (var task : tasks) if (task.get(15, TimeUnit.SECONDS)) accepted++;
            assertThat(accepted).isEqualTo(10);
        }
    }

    @Test
    void multipartApiRunsBothEngineStagesWithOriginalBytesAndOnlyLeavesRateLimitRecords() throws Exception {
        List<String> bodies = new ArrayList<>();
        List<String> paths = new ArrayList<>();
        List<String> keys = new ArrayList<>();
        AtomicBoolean offline = new AtomicBoolean();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/searches", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1);
            bodies.add(body);
            paths.add(exchange.getRequestURI().getPath());
            keys.add(exchange.getRequestHeaders().getFirst("Idempotency-Key"));
            var matcher = Pattern.compile("\"request_id\"\\s*:\\s*\"([^\"]+)\"").matcher(body);
            if (!matcher.find()) throw new IllegalStateException("Missing request id.");
            String id = matcher.group(1);
            String json = offline.get() ? "{}" : exchange.getRequestURI().getPath().endsWith("input-pattern")
                ? """
                    {"status":"ok","request_id":"%s","input_pattern":{"assetClass":"crypto","market":"binance",
                    "symbol":"BTCUSDT","exchange":"BINANCE","timeframe":"1h","points":[1,2],"pointCount":2},
                    "search_context":{"schemaVersion":"test","requestId":"%s"}}
                    """.formatted(id, id)
                : """
                    {"status":"not_found","request_id":"%s","result_set":{"status":"not_found","resultCount":0,"results":[]}}
                    """.formatted(id);
            byte[] payload = json.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(offline.get() ? 503 : 200, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        server.start();
        try {
            var engine = new SearchEngineClient(new SearchEngineProperties("http://127.0.0.1:" + server.getAddress().getPort(), 1, 2),
                JsonMapper.builder().build(), ObservationRegistry.NOOP);
            var availability = mock(SearchEngineAvailabilityService.class);
            when(availability.defaultEngineId()).thenReturn("v1");
            var identityResolver = new GuestSearchIdentity(properties);
            var service = new GuestChartSearchService(first, properties, engine, availability);
            var mvc = MockMvcBuilders.standaloneSetup(new GuestChartSearchController(service, identityResolver, properties))
                .setControllerAdvice(new ChatApiExceptionHandler()).build();
            var initialized = mvc.perform(get("/api/v1/public/chart-search/session")).andExpect(status().isOk()).andReturn();
            var cookies = initialized.getResponse().getCookies();
            var request = new MockHttpServletRequest();
            request.setCookies(cookies);
            var identity = identityResolver.resolve(request);
            ownKeys.addAll(first.keys(identity));
            var output = new ByteArrayOutputStream();
            ImageIO.write(new BufferedImage(12, 8, BufferedImage.TYPE_INT_ARGB), "png", output);
            var image = new MockMultipartFile("image", "original.png", "image/png", output.toByteArray());

            mvc.perform(multipart("/api/v1/public/chart-search").file(image).cookie(cookies))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("NOT_FOUND"));

            assertThat(paths).containsExactly("/api/v1/searches/input-pattern", "/api/v1/searches/results");
            assertThat(bodies.getFirst()).contains(new String(image.getBytes(), StandardCharsets.ISO_8859_1))
                .doesNotContain("thread_id", "user_message_id", "image_ref");
            assertThat(keys.getFirst()).startsWith("chart-search:guest-").endsWith(":input-pattern");
            assertThat(keys.get(1)).isEqualTo(keys.getFirst().replace(":input-pattern", ":results"));
            assertThat(redis.keys(properties.namespace() + ":*")).containsExactlyInAnyOrderElementsOf(first.keys(identity).subList(0, 2));
            assertThat(redis.opsForZSet().zCard(first.keys(identity).getFirst())).isEqualTo(1);

            offline.set(true);
            mvc.perform(multipart("/api/v1/public/chart-search").file(image).cookie(cookies))
                .andExpect(status().isServiceUnavailable()).andExpect(jsonPath("$.code").value("SEARCH_ENGINE_UNAVAILABLE"));
            assertThat(redis.opsForZSet().zCard(first.keys(identity).getFirst())).isEqualTo(1);
        } finally {
            server.stop(0);
        }
    }

    private GuestSearchIdentity.Identity identity(String cookie, String ip) {
        var identity = new GuestSearchIdentity.Identity(cookie, ip);
        ownKeys.addAll(first.keys(identity));
        return identity;
    }

    private void assertLimited(Runnable action, String code) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ChatApiException.class, error -> {
            assertThat(error.getCode()).isEqualTo(code);
            assertThat(((Number) error.getDetails().get("retryAfterSeconds")).longValue()).isPositive();
        });
    }

    private static String environment(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
