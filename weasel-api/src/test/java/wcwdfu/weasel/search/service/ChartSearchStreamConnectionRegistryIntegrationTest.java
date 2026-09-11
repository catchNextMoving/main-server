package wcwdfu.weasel.search.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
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
import wcwdfu.weasel.search.config.ChartSearchStreamConnectionProperties;

@Tag("medium")
class ChartSearchStreamConnectionRegistryIntegrationTest {

    private static LettuceConnectionFactory blueFactory;
    private static LettuceConnectionFactory greenFactory;
    private static StringRedisTemplate blueRedis;
    private static StringRedisTemplate greenRedis;
    private ChartSearchStreamConnectionRegistry blue;
    private ChartSearchStreamConnectionRegistry green;
    private String namespace;

    @BeforeAll
    static void connect() {
        blueFactory = connectionFactory();
        greenFactory = connectionFactory();
        blueRedis = new StringRedisTemplate(blueFactory);
        greenRedis = new StringRedisTemplate(greenFactory);
    }

    @BeforeEach
    void setUp() {
        namespace = "weasel:test:sse:" + UUID.randomUUID();
        var properties = new ChartSearchStreamConnectionProperties(4, 60000, namespace, 15000);
        blue = new ChartSearchStreamConnectionRegistry(blueRedis, properties);
        green = new ChartSearchStreamConnectionRegistry(greenRedis, properties);
    }

    @AfterEach
    void cleanOwnKeys() {
        blueRedis.delete(List.of(key(1), key(2)));
    }

    @AfterAll
    static void disconnect() {
        if (blueFactory != null) blueFactory.destroy();
        if (greenFactory != null) greenFactory.destroy();
    }

    @Test
    void limitsCombinedConnectionsAcrossInstancesAndSeparatesAccounts() {
        blue.acquire(1L, null);
        blue.acquire(1L, null);
        green.acquire(1L, null);
        green.acquire(1L, null);

        assertThatThrownBy(() -> green.acquire(1L, null))
            .isInstanceOfSatisfying(ChatApiException.class, exception -> {
                assertThat(exception.getStatus().value()).isEqualTo(429);
                assertThat(exception.getCode()).isEqualTo("ACCOUNT_SSE_CONNECTION_LIMIT_EXCEEDED");
                assertThat(exception.getDetails()).containsEntry("maxConnections", 4);
                assertThat((long) exception.getDetails().get("retryAfterSeconds")).isBetween(1L, 60L);
            });
        assertThat(blueRedis.opsForHash().size(key(1))).isEqualTo(4);
        assertThat(blueRedis.getExpire(key(1), TimeUnit.MILLISECONDS)).isBetween(1L, 60000L);
        green.acquire(2L, null);
    }

    @Test
    void concurrentAdmissionsAcrossInstancesNeverReserveMoreThanFour() throws Exception {
        CountDownLatch ready = new CountDownLatch(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        try (var executor = Executors.newFixedThreadPool(8)) {
            for (int index = 0; index < 8; index++) {
                var registry = index % 2 == 0 ? blue : green;
                results.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Start timed out.");
                    try {
                        registry.acquire(1L, null);
                        return true;
                    } catch (ChatApiException exception) {
                        assertThat(exception.getStatus().value()).isEqualTo(429);
                        return false;
                    }
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            int accepted = 0;
            for (var result : results) {
                if (result.get(15, TimeUnit.SECONDS)) accepted++;
            }
            assertThat(accepted).isEqualTo(4);
        }
        assertThat(blueRedis.opsForHash().size(key(1))).isEqualTo(4);
    }

    @Test
    void reconnectAtCapacityTransfersOwnershipAndOldCallbacksCannotDeleteIt() {
        var original = blue.acquire(1L, null);
        for (int index = 0; index < 3; index++) blue.acquire(1L, null);

        var replacement = green.acquire(1L, original.eventId());

        assertThat(replacement.connectionId()).isEqualTo(original.connectionId());
        assertThat(replacement.ownerToken()).isNotEqualTo(original.ownerToken());
        assertThat(blue.renew(original)).isFalse();
        blue.release(original);
        assertThat(green.renew(replacement)).isTrue();
        assertThat(blueRedis.opsForHash().size(key(1))).isEqualTo(4);
        assertThatThrownBy(() -> blue.acquire(1L, null)).isInstanceOf(ChatApiException.class);
        green.release(replacement);
        blue.release(original);
        blue.acquire(1L, null);
    }

    @Test
    void expiredSlotsAreReclaimedAndOldOwnersCannotResurrectThem() {
        var orphan = blue.acquire(1L, null);
        for (int index = 0; index < 3; index++) green.acquire(1L, null);
        blueRedis.opsForHash().put(key(1), orphan.connectionId().toString(), orphan.ownerToken() + ":0");

        assertThat(blue.renew(orphan)).isFalse();
        green.acquire(1L, null);

        assertThat(blueRedis.opsForHash().hasKey(key(1), orphan.connectionId().toString())).isFalse();
        assertThat(blueRedis.opsForHash().size(key(1))).isEqualTo(4);
    }

    @Test
    void lostRedisStateClosesOldOwnershipAndAllowsAFreshReconnect() {
        var original = blue.acquire(1L, null);
        blueRedis.delete(key(1));

        assertThat(blue.renew(original)).isFalse();
        var replacement = green.acquire(1L, original.eventId());
        blue.release(original);

        assertThat(green.renew(replacement)).isTrue();
        assertThat(blueRedis.opsForHash().size(key(1))).isEqualTo(1);
    }

    @Test
    void eventIdsCannotReplaceAnotherAccountsConnections() {
        var firstAccount = blue.acquire(1L, null);
        var secondAccount = green.acquire(2L, firstAccount.eventId());

        green.release(secondAccount);

        assertThat(blue.renew(firstAccount)).isTrue();
        assertThat(blueRedis.opsForHash().size(key(1))).isEqualTo(1);
    }

    @Test
    void oldEventFormatsStartNewConnectionsWithinTheSameQuota() {
        var first = blue.acquire(1L, "123:RUNNING:SEARCHING");
        var second = green.acquire(1L, "sse:not-a-valid-uuid");

        assertThat(first.connectionId()).isNotEqualTo(second.connectionId());
        assertThat(blueRedis.opsForHash().size(key(1))).isEqualTo(2);
    }

    @Test
    void blueShutdownCannotReleaseTheConnectionAlreadyReattachedToGreen() {
        var queries = org.mockito.Mockito.mock(ChartSearchQueryService.class);
        org.mockito.Mockito.when(queries.threadOwnerId("sub", 10L)).thenReturn(1L);
        org.mockito.Mockito.when(queries.threadSnapshot("sub", 10L))
            .thenReturn(new ChartSearchThreadSnapshot(1L, List.of()));
        var publisher = org.mockito.Mockito.mock(ChartSearchRedisEventPublisher.class);
        var blueStreams = new ChartSearchStreamService(
            queries, publisher, blue, new SimpleMeterRegistry(), 1800000, 3000
        );
        var greenStreams = new ChartSearchStreamService(
            queries, publisher, green, new SimpleMeterRegistry(), 1800000, 3000
        );
        try {
            blueStreams.subscribe("sub", 10L, null);
            String connectionId = (String) blueRedis.opsForHash().keys(key(1)).iterator().next();
            for (int index = 0; index < 3; index++) blueStreams.subscribe("sub", 10L, null);

            greenStreams.subscribe("sub", 10L, "sse:" + connectionId);
            assertThat(blueRedis.opsForHash().size(key(1))).isEqualTo(4);
            blueStreams.closeForShutdown();
            greenStreams.heartbeat();

            assertThat(blueRedis.opsForHash().size(key(1))).isEqualTo(1);
            assertThat(blueRedis.opsForHash().hasKey(key(1), connectionId)).isTrue();
        } finally {
            blueStreams.closeForShutdown();
            greenStreams.closeForShutdown();
        }
        assertThat(blueRedis.hasKey(key(1))).isFalse();
    }

    private String key(long userId) { return namespace + ":{" + userId + "}"; }

    private static LettuceConnectionFactory connectionFactory() {
        var configuration = new RedisStandaloneConfiguration(
            environment("TEST_REDIS_HOST", "localhost"),
            Integer.parseInt(environment("TEST_REDIS_PORT", "6379"))
        );
        configuration.setDatabase(Integer.parseInt(environment("TEST_REDIS_DATABASE", "15")));
        String password = environment("TEST_REDIS_PASSWORD", "");
        if (!password.isEmpty()) configuration.setPassword(password);
        var factory = new LettuceConnectionFactory(configuration);
        factory.afterPropertiesSet();
        factory.start();
        return factory;
    }

    private static String environment(String key, String fallback) {
        String value = System.getenv(key);
        return value == null || value.isBlank() ? fallback : value;
    }
}
