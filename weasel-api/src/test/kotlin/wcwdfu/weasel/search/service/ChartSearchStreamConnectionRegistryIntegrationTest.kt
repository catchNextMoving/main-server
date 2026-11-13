package wcwdfu.weasel.search.service

import java.util.ArrayList
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.*
import org.mockito.Mockito
import org.springframework.data.redis.connection.RedisStandaloneConfiguration
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse
import wcwdfu.weasel.search.config.ChartSearchStreamConnectionProperties
import java.util.*
import java.util.concurrent.*
import java.util.function.Consumer

@Tag("medium")
class ChartSearchStreamConnectionRegistryIntegrationTest {
    private var blue: ChartSearchStreamConnectionRegistry? = null
    private var green: ChartSearchStreamConnectionRegistry? = null
    private var namespace: String? = null

    @BeforeEach
    fun setUp() {
        namespace = "weasel:test:sse:" + UUID.randomUUID()
        val properties = ChartSearchStreamConnectionProperties(4, 60000, namespace!!, 15000)
        blue = ChartSearchStreamConnectionRegistry(blueRedis!!, properties)
        green = ChartSearchStreamConnectionRegistry(greenRedis!!, properties)
    }

    @AfterEach
    fun cleanOwnKeys() { blueRedis!!.delete(java.util.List.of<String>(key(1), key(2))) }

    @Test
    fun limitsCombinedConnectionsAcrossInstancesAndSeparatesAccounts() {
        blue!!.acquire(1L, null)
        blue!!.acquire(1L, null)
        green!!.acquire(1L, null)
        green!!.acquire(1L, null)

        Assertions.assertThatThrownBy(ThrowingCallable { green!!.acquire(1L, null) })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { exception: ChatApiException ->
                    Assertions.assertThat(exception.status.value()).isEqualTo(429)
                    Assertions.assertThat(exception.code).isEqualTo("ACCOUNT_SSE_CONNECTION_LIMIT_EXCEEDED")
                    Assertions.assertThat<String?, Any?>(exception.details).containsEntry("maxConnections", 4)
                    Assertions.assertThat(exception.details!!.get("retryAfterSeconds") as Long).isBetween(1L, 60L)
                })
        Assertions.assertThat(blueRedis!!.opsForHash<Any?, Any?>().size(key(1))).isEqualTo(4)
        Assertions.assertThat(blueRedis!!.getExpire(key(1), TimeUnit.MILLISECONDS)).isBetween(1L, 60000L)
        green!!.acquire(2L, null)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun concurrentAdmissionsAcrossInstancesNeverReserveMoreThanFour() {
        val ready = CountDownLatch(8)
        val start = CountDownLatch(1)
        val results: MutableList<Future<Boolean>> = ArrayList<Future<Boolean>>()
        Executors.newFixedThreadPool(8).use { executor ->
            for (index in 0..7) {
                val registry = (if (index % 2 == 0) blue else green)!!
                results.add(executor.submit<Boolean?>(Callable {
                    ready.countDown()
                    check(start.await(10, TimeUnit.SECONDS)) { "Start timed out." }
                    try {
                        registry.acquire(1L, null)
                        return@Callable true
                    } catch (exception: ChatApiException) {
                        Assertions.assertThat(exception.status.value()).isEqualTo(429)
                        return@Callable false
                    }
                }))
            }
            Assertions.assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue()
            start.countDown()
            var accepted = 0
            for (result in results) { if (result.get(15, TimeUnit.SECONDS)) accepted++ }
            Assertions.assertThat(accepted).isEqualTo(4)
        }
        Assertions.assertThat(blueRedis!!.opsForHash<Any?, Any?>().size(key(1))).isEqualTo(4)
    }

    @Test
    fun reconnectAtCapacityTransfersOwnershipAndOldCallbacksCannotDeleteIt() {
        val original = blue!!.acquire(1L, null)
        for (index in 0..2) blue!!.acquire(1L, null)

        val replacement = green!!.acquire(1L, original.eventId())

        Assertions.assertThat<UUID?>(replacement.connectionId).isEqualTo(original.connectionId)
        Assertions.assertThat<UUID?>(replacement.ownerToken).isNotEqualTo(original.ownerToken)
        Assertions.assertThat(blue!!.renew(original)).isFalse()
        blue!!.release(original)
        Assertions.assertThat(green!!.renew(replacement)).isTrue()
        Assertions.assertThat(blueRedis!!.opsForHash<Any?, Any?>().size(key(1))).isEqualTo(4)
        Assertions.assertThatThrownBy(ThrowingCallable { blue!!.acquire(1L, null) })
            .isInstanceOf(ChatApiException::class.java)
        green!!.release(replacement)
        blue!!.release(original)
        blue!!.acquire(1L, null)
    }

    @Test
    fun expiredSlotsAreReclaimedAndOldOwnersCannotResurrectThem() {
        val orphan = blue!!.acquire(1L, null)
        for (index in 0..2) green!!.acquire(1L, null)
        blueRedis!!.opsForHash<Any?, Any?>()
            .put(key(1), orphan.connectionId.toString(), orphan.ownerToken.toString() + ":0")

        Assertions.assertThat(blue!!.renew(orphan)).isFalse()
        green!!.acquire(1L, null)

        Assertions.assertThat(blueRedis!!.opsForHash<Any?, Any?>().hasKey(key(1), orphan.connectionId.toString()))
            .isFalse()
        Assertions.assertThat(blueRedis!!.opsForHash<Any?, Any?>().size(key(1))).isEqualTo(4)
    }

    @Test
    fun lostRedisStateClosesOldOwnershipAndAllowsAFreshReconnect() {
        val original = blue!!.acquire(1L, null)
        blueRedis!!.delete(key(1))

        Assertions.assertThat(blue!!.renew(original)).isFalse()
        val replacement = green!!.acquire(1L, original.eventId())
        blue!!.release(original)

        Assertions.assertThat(green!!.renew(replacement)).isTrue()
        Assertions.assertThat(blueRedis!!.opsForHash<Any?, Any?>().size(key(1))).isEqualTo(1)
    }

    @Test
    fun eventIdsCannotReplaceAnotherAccountsConnections() {
        val firstAccount = blue!!.acquire(1L, null)
        val secondAccount = green!!.acquire(2L, firstAccount.eventId())

        green!!.release(secondAccount)

        Assertions.assertThat(blue!!.renew(firstAccount)).isTrue()
        Assertions.assertThat(blueRedis!!.opsForHash<Any?, Any?>().size(key(1))).isEqualTo(1)
    }

    @Test
    fun oldEventFormatsStartNewConnectionsWithinTheSameQuota() {
        val first = blue!!.acquire(1L, "123:RUNNING:SEARCHING")
        val second = green!!.acquire(1L, "sse:not-a-valid-uuid")

        Assertions.assertThat<UUID?>(first.connectionId).isNotEqualTo(second.connectionId)
        Assertions.assertThat(blueRedis!!.opsForHash<Any?, Any?>().size(key(1))).isEqualTo(2)
    }

    @Test
    fun blueShutdownCannotReleaseTheConnectionAlreadyReattachedToGreen() {
        val queries: ChartSearchQueryService =
            Mockito.mock<ChartSearchQueryService>(ChartSearchQueryService::class.java)
        org.mockito.kotlin.whenever(queries.threadOwnerId("sub", 10L)).thenReturn(1L)
        org.mockito.kotlin.whenever(queries.threadSnapshot("sub", 10L))
            .thenReturn(ChartSearchThreadSnapshot(1L, mutableListOf<ChartSearchStatusResponse>()))
        val publisher: ChartSearchRedisEventPublisher? =
            Mockito.mock<ChartSearchRedisEventPublisher>(ChartSearchRedisEventPublisher::class.java)
        val blueStreams = ChartSearchStreamService(
            queries, publisher!!, blue!!, SimpleMeterRegistry(), 1800000, 3000
        )
        val greenStreams = ChartSearchStreamService(
            queries, publisher, green!!, SimpleMeterRegistry(), 1800000, 3000
        )
        try {
            blueStreams.subscribe("sub", 10L, null)
            val connectionId = blueRedis!!.opsForHash<Any?, Any?>().keys(key(1)).iterator().next() as String
            for (index in 0..2) blueStreams.subscribe("sub", 10L, null)

            greenStreams.subscribe("sub", 10L, "sse:" + connectionId)
            Assertions.assertThat(blueRedis!!.opsForHash<Any?, Any?>().size(key(1))).isEqualTo(4)
            blueStreams.closeForShutdown()
            greenStreams.heartbeat()

            Assertions.assertThat(blueRedis!!.opsForHash<Any?, Any?>().size(key(1))).isEqualTo(1)
            Assertions.assertThat(blueRedis!!.opsForHash<Any?, Any?>().hasKey(key(1), connectionId)).isTrue()
        } finally {
            blueStreams.closeForShutdown()
            greenStreams.closeForShutdown()
        }
        Assertions.assertThat(blueRedis!!.hasKey(key(1))).isFalse()
    }

    private fun key(userId: Long): String { return namespace + ":{" + userId + "}" }

    companion object {
        private var blueFactory: LettuceConnectionFactory? = null
        private var greenFactory: LettuceConnectionFactory? = null
        private var blueRedis: StringRedisTemplate? = null
        private var greenRedis: StringRedisTemplate? = null

        @BeforeAll
        @JvmStatic
        fun connect() {
            blueFactory = connectionFactory()
            greenFactory = connectionFactory()
            blueRedis = StringRedisTemplate(blueFactory!!)
            greenRedis = StringRedisTemplate(greenFactory!!)
        }

        @AfterAll
        @JvmStatic
        fun disconnect() {
            if (blueFactory != null) blueFactory!!.destroy()
            if (greenFactory != null) greenFactory!!.destroy()
        }

        private fun connectionFactory(): LettuceConnectionFactory {
            val configuration = RedisStandaloneConfiguration(
                environment("TEST_REDIS_HOST", "localhost"),
                environment("TEST_REDIS_PORT", "6379").toInt()
            )
            configuration.setDatabase(environment("TEST_REDIS_DATABASE", "15").toInt())
            val password: String = environment("TEST_REDIS_PASSWORD", "")
            if (!password.isEmpty()) configuration.setPassword(password)
            val factory = LettuceConnectionFactory(configuration)
            factory.afterPropertiesSet()
            factory.start()
            return factory
        }

        private fun environment(key: String?, fallback: String): String {
            val value = System.getenv(key)
            return if (value == null || value.isBlank()) fallback else value
        }
    }
}
