package wcwdfu.weasel.search.service

import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.MockMvc
import org.mockito.Mockito
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import java.util.ArrayList
import java.util.HashSet
import java.util.UUID
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern
import javax.imageio.ImageIO
import io.micrometer.observation.ObservationRegistry
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import tools.jackson.databind.json.JsonMapper
import wcwdfu.weasel.chat.api.ChatApiExceptionHandler
import wcwdfu.weasel.search.api.GuestChartSearchController
import wcwdfu.weasel.search.config.SearchEngineProperties
import wcwdfu.weasel.search.infra.SearchEngineClient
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
import org.springframework.data.redis.connection.RedisStandaloneConfiguration
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory
import org.springframework.data.redis.core.StringRedisTemplate
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.config.GuestSearchProperties

import com.sun.net.httpserver.HttpServer

@org.junit.jupiter.api.Tag("medium")
class GuestSearchAdmissionPolicyIntegrationTest {
    private var first: GuestSearchAdmissionPolicy? = null
    private var second: GuestSearchAdmissionPolicy? = null
    private var properties: GuestSearchProperties? = null
    private val ownKeys: kotlin.collections.MutableSet<kotlin.String> = HashSet<kotlin.String>()

    @BeforeEach
    fun setUp() { setUpCapacity(2) }

    private fun setUpCapacity(capacity: Int) {
        properties = GuestSearchProperties(
            10, 10, 3600, capacity, 120,
            "weasel:test:guest:" + java.util.UUID.randomUUID(), "", false, 8388608, 16000000
        )
        first = GuestSearchAdmissionPolicy(GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!, properties!!)
        second = GuestSearchAdmissionPolicy(GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!, properties!!)
    }

    @AfterEach
    fun cleanOwnKeys() { GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.delete(ownKeys) }

    @org.junit.jupiter.api.Test
    fun allowsTenThenBlocksTheEleventhAcrossServiceInstancesAndExpiresIdleHistory() {
        val identity = identity("cookie", "ip")
        for (index in 0..9) first!!.finish(first!!.acquire(identity), false)
        assertLimited(java.lang.Runnable { second!!.acquire(identity) }, "GUEST_SEARCH_RATE_LIMIT_EXCEEDED")
        for (key in first!!.keys(identity).subList(0, 2)) {
            org.assertj.core.api.Assertions.assertThat(
                GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.opsForZSet().zCard(key)
            ).isEqualTo(10)
            org.assertj.core.api.Assertions.assertThat(
                GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.getExpire(
                    key
                )
            ).isBetween(1L, 3600L)
        }
        org.assertj.core.api.Assertions.assertThat(
            GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.hasKey(
                first!!.keys(identity).get(2)
            )
        ).isFalse()
    }

    @org.junit.jupiter.api.Test
    fun cookieChangesDoNotBypassIpQuotaAndIpChangesDoNotBypassCookieQuota() {
        for (index in 0..9) first!!.finish(first!!.acquire(identity("cookie-" + index, "shared-ip")), false)
        assertLimited(
            java.lang.Runnable { second!!.acquire(identity("new-cookie", "shared-ip")) },
            "GUEST_SEARCH_RATE_LIMIT_EXCEEDED"
        )
        for (index in 0..9) first!!.finish(first!!.acquire(identity("stable-cookie", "ip-" + index)), false)
        assertLimited(
            java.lang.Runnable { second!!.acquire(identity("stable-cookie", "new-ip")) },
            "GUEST_SEARCH_RATE_LIMIT_EXCEEDED"
        )
    }

    @org.junit.jupiter.api.Test
    fun removesExpiredRequestsFromTheRollingWindow() {
        val identity = identity("cookie", "ip")
        for (index in 0..9) first!!.finish(first!!.acquire(identity), false)
        for (key in first!!.keys(identity).subList(0, 2)) {
            for (id in GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.opsForZSet()
                .range(key, 0, -1)) GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.opsForZSet()
                .add(key, id, 0.0)
        }
        val permit = second!!.acquire(identity)
        org.assertj.core.api.Assertions.assertThat(
            GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.opsForZSet()
                .zCard(first!!.keys(identity).first())
        ).isEqualTo(1)
        second!!.finish(permit, false)
    }

    @org.junit.jupiter.api.Test
    fun rejectsOverlappingSearchWithoutChargingAndRefundIsIdempotent() {
        val identity = identity("cookie", "ip")
        val original = first!!.acquire(identity)
        assertLimited(java.lang.Runnable { second!!.acquire(identity) }, "GUEST_SEARCH_ALREADY_RUNNING")
        org.assertj.core.api.Assertions.assertThat(
            GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.opsForZSet()
                .zCard(first!!.keys(identity).first())
        ).isEqualTo(1)
        first!!.finish(original, true)
        val replacement = second!!.acquire(identity)
        first!!.finish(original, true)
        org.assertj.core.api.Assertions.assertThat(
            GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.opsForValue().get(first!!.keys(identity).get(2))
        ).isEqualTo(replacement.requestId)
        org.assertj.core.api.Assertions.assertThat(
            GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.opsForZSet()
                .zCard(first!!.keys(identity).first())
        ).isEqualTo(1)
        second!!.finish(replacement, false)
    }

    @org.junit.jupiter.api.Test
    fun capacityRejectionDoesNotChargeEitherQuota() {
        first!!.acquire(identity("a", "ip-a"))
        second!!.acquire(identity("b", "ip-b"))
        val third = identity("c", "ip-c")
        assertLimited(java.lang.Runnable { first!!.acquire(third) }, "SEARCH_CAPACITY_EXCEEDED")
        org.assertj.core.api.Assertions.assertThat(
            GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.hasKey(
                first!!.keys(third).first()
            )
        ).isFalse()
        org.assertj.core.api.Assertions.assertThat(
            GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.hasKey(
                first!!.keys(third).get(1)
            )
        ).isFalse()
    }

    @org.junit.jupiter.api.Test
    @kotlin.Throws(java.lang.Exception::class)
    fun parallelAdmissionsNeverExceedGlobalCapacity() {
        val start: CountDownLatch = CountDownLatch(1)
        val identities: kotlin.collections.MutableList<GuestSearchIdentity.Identity> =
            java.util.ArrayList<GuestSearchIdentity.Identity>()
        for (index in 0..15) identities.add(identity("cookie-" + index, "ip-" + index))
        Executors.newFixedThreadPool(16).use { executor ->
            val tasks: kotlin.collections.MutableList<java.util.concurrent.Future<Boolean>> =
                java.util.ArrayList<java.util.concurrent.Future<Boolean>>()
            for (index in 0..15) {
                val registry = (if (index % 2 == 0) first else second)!!
                val identity = identities.get(index)
                tasks.add(executor.submit<Boolean?>(java.util.concurrent.Callable {
                    start.await(10, java.util.concurrent.TimeUnit.SECONDS)
                    try {
                        registry.acquire(identity)
                        return@Callable true
                    } catch (exception: ChatApiException) {
                        org.assertj.core.api.Assertions.assertThat(exception.code)
                            .isEqualTo("SEARCH_CAPACITY_EXCEEDED")
                        return@Callable false
                    }
                }))
            }
            start.countDown()
            var accepted = 0
            for (task in tasks) if (task.get(15, java.util.concurrent.TimeUnit.SECONDS)) accepted++
            org.assertj.core.api.Assertions.assertThat(accepted).isEqualTo(2)
        }
    }

    @org.junit.jupiter.api.Test
    fun expiredGlobalLeasesDoNotBlockNewWork() {
        val a = first!!.acquire(identity("a", "ip-a"))
        val b = second!!.acquire(identity("b", "ip-b"))
        val global = first!!.keys(a.identity!!).get(3)
        GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.opsForZSet().add(global, a.requestId!!, 0.0)
        GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.opsForZSet().add(global, b.requestId!!, 0.0)
        org.assertj.core.api.Assertions.assertThat<GuestSearchAdmissionPolicy.Permit?>(
            first!!.acquire(
                identity(
                    "c",
                    "ip-c"
                )
            )
        ).isNotNull()
    }

    @org.junit.jupiter.api.Test
    @kotlin.Throws(java.lang.Exception::class)
    fun concurrentCookieRotationCannotExceedTenIpReservations() {
        setUpCapacity(32)
        val start: CountDownLatch = CountDownLatch(1)
        val identities: kotlin.collections.MutableList<GuestSearchIdentity.Identity> =
            java.util.ArrayList<GuestSearchIdentity.Identity>()
        for (index in 0..15) identities.add(identity("cookie-" + index, "shared-ip"))
        Executors.newFixedThreadPool(16).use { executor ->
            val tasks: kotlin.collections.MutableList<java.util.concurrent.Future<Boolean>> =
                java.util.ArrayList<java.util.concurrent.Future<Boolean>>()
            for (identity in identities) tasks.add(executor.submit<Boolean?>(java.util.concurrent.Callable {
                start.await(10, java.util.concurrent.TimeUnit.SECONDS)
                try {
                    first!!.acquire(identity)
                    return@Callable true
                } catch (exception: ChatApiException) {
                    org.assertj.core.api.Assertions.assertThat(exception.code)
                        .isEqualTo("GUEST_SEARCH_RATE_LIMIT_EXCEEDED")
                    return@Callable false
                }
            }))
            start.countDown()
            var accepted = 0
            for (task in tasks) if (task.get(15, java.util.concurrent.TimeUnit.SECONDS)) accepted++
            org.assertj.core.api.Assertions.assertThat(accepted).isEqualTo(10)
        }
    }

    @org.junit.jupiter.api.Test
    @kotlin.Throws(java.lang.Exception::class)
    fun multipartApiRunsBothEngineStagesWithOriginalBytesAndOnlyLeavesRateLimitRecords() {
        val bodies: kotlin.collections.MutableList<kotlin.String> = java.util.ArrayList<kotlin.String>()
        val paths: kotlin.collections.MutableList<kotlin.String> = java.util.ArrayList<kotlin.String>()
        val keys: kotlin.collections.MutableList<kotlin.String> = java.util.ArrayList<kotlin.String>()
        val offline: AtomicBoolean = AtomicBoolean()
        val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/searches", { exchange ->
            val body = String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.ISO_8859_1)
            bodies.add(body)
            paths.add(exchange.getRequestURI().getPath())
            keys.add(exchange.getRequestHeaders().getFirst("Idempotency-Key"))
            val matcher = java.util.regex.Pattern.compile("\"request_id\"\\s*:\\s*\"([^\"]+)\"").matcher(body)
            check(matcher.find()) { "Missing request id." }
            val id = matcher.group(1)
            val json = if (offline.get()) "{}" else if (exchange.getRequestURI().getPath().endsWith("input-pattern"))
                """{"status":"ok","request_id":"%s","input_pattern":{"assetClass":"crypto","market":"binance",
"symbol":"BTCUSDT","exchange":"BINANCE","timeframe":"1h","points":[1,2],"pointCount":2},
"search_context":{"schemaVersion":"test","requestId":"%s"}}""".format(id, id)
            else
                """{"status":"not_found","request_id":"%s","result_set":{"status":"not_found","resultCount":0,"results":[]}}""".format(id)
            val payload: ByteArray = json.toByteArray(java.nio.charset.StandardCharsets.UTF_8)
            exchange.getResponseHeaders().set("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (offline.get()) 503 else 200, payload.size.toLong())
            exchange.getResponseBody().write(payload)
            exchange.close()
        })
        server.start()
        try {
            val engine: SearchEngineClient = SearchEngineClient(
                SearchEngineProperties("http://127.0.0.1:" + server.getAddress().getPort(), 1, 2),
                tools.jackson.databind.json.JsonMapper.builder().build(), ObservationRegistry.NOOP
            )
            val availability: SearchEngineAvailabilityService =
                Mockito.mock<SearchEngineAvailabilityService>(SearchEngineAvailabilityService::class.java)
            org.mockito.kotlin.whenever(availability.defaultEngineId()).thenReturn("v1")
            val identityResolver = GuestSearchIdentity(properties!!)
            val service = GuestChartSearchService(first!!, properties!!, engine, availability)
            val mvc: MockMvc =
                MockMvcBuilders.standaloneSetup(GuestChartSearchController(service, identityResolver, properties!!))
                    .setControllerAdvice(ChatApiExceptionHandler()).build()
            val initialized: MvcResult = mvc.perform(MockMvcRequestBuilders.get("/api/v1/public/chart-search/session"))
                .andExpect(MockMvcResultMatchers.status().isOk()).andReturn()
            val cookies: kotlin.Array<out jakarta.servlet.http.Cookie> = initialized.response.getCookies()
            val request: MockHttpServletRequest = MockHttpServletRequest()
            request.setCookies(*cookies)
            val identity = identityResolver.resolve(request)
            ownKeys.addAll(first!!.keys(identity))
            val output = java.io.ByteArrayOutputStream()
            ImageIO.write(BufferedImage(12, 8, BufferedImage.TYPE_INT_ARGB), "png", output)
            val image: MockMultipartFile = MockMultipartFile("image", "original.png", "image/png", output.toByteArray())

            mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/public/chart-search").file(image).cookie(*cookies))
                .andExpect(MockMvcResultMatchers.status().isOk())
                .andExpect(MockMvcResultMatchers.jsonPath("$.status").value("NOT_FOUND"))

            org.assertj.core.api.Assertions.assertThat<kotlin.String?>(paths)
                .containsExactly("/api/v1/searches/input-pattern", "/api/v1/searches/results")
            org.assertj.core.api.Assertions.assertThat(bodies.first())
                .contains(String(image.getBytes(), java.nio.charset.StandardCharsets.ISO_8859_1))
                .doesNotContain("thread_id", "user_message_id", "image_ref")
            org.assertj.core.api.Assertions.assertThat(keys.first()).startsWith("chart-search:guest-")
                .endsWith(":input-pattern")
            org.assertj.core.api.Assertions.assertThat(keys.get(1))
                .isEqualTo(keys.first().replace(":input-pattern", ":results"))
            org.assertj.core.api.Assertions.assertThat<kotlin.String?>(
                GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.keys(
                    properties!!.namespace + ":*"
                )
            ).containsExactlyInAnyOrderElementsOf(first!!.keys(identity).subList(0, 2))
            org.assertj.core.api.Assertions.assertThat(
                GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.opsForZSet()
                    .zCard(first!!.keys(identity).first())
            ).isEqualTo(1)

            offline.set(true)
            mvc.perform(MockMvcRequestBuilders.multipart("/api/v1/public/chart-search").file(image).cookie(*cookies))
                .andExpect(MockMvcResultMatchers.status().isServiceUnavailable())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("SEARCH_ENGINE_UNAVAILABLE"))
            org.assertj.core.api.Assertions.assertThat(
                GuestSearchAdmissionPolicyIntegrationTest.Companion.redis!!.opsForZSet()
                    .zCard(first!!.keys(identity).first())
            ).isEqualTo(1)
        } finally {
            server.stop(0)
        }
    }

    private fun identity(cookie: kotlin.String?, ip: kotlin.String?): GuestSearchIdentity.Identity {
        val identity = GuestSearchIdentity.Identity(cookie, ip)
        ownKeys.addAll(first!!.keys(identity))
        return identity
    }

    private fun assertLimited(action: java.lang.Runnable, code: kotlin.String?) {
        org.assertj.core.api.Assertions.assertThatThrownBy(ThrowingCallable { action.run() })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                java.util.function.Consumer { error: ChatApiException ->
                    org.assertj.core.api.Assertions.assertThat(error.code).isEqualTo(code)
                    org.assertj.core.api.Assertions.assertThat(
                        (error.details!!.get("retryAfterSeconds") as kotlin.Number).toLong()
                    ).isPositive()
                })
    }

    companion object {
        private var factory: LettuceConnectionFactory? = null
        private var redis: StringRedisTemplate? = null

        @BeforeAll
        @JvmStatic
        fun connect() {
            val configuration: RedisStandaloneConfiguration = RedisStandaloneConfiguration(
                GuestSearchAdmissionPolicyIntegrationTest.Companion.environment("TEST_REDIS_HOST", "localhost"),
                GuestSearchAdmissionPolicyIntegrationTest.Companion.environment("TEST_REDIS_PORT", "6379").toInt()
            )
            configuration.setDatabase(
                GuestSearchAdmissionPolicyIntegrationTest.Companion.environment(
                    "TEST_REDIS_DATABASE",
                    "15"
                ).toInt()
            )
            val password: kotlin.String =
                GuestSearchAdmissionPolicyIntegrationTest.Companion.environment("TEST_REDIS_PASSWORD", "")
            if (!password.isBlank()) configuration.setPassword(password)
            GuestSearchAdmissionPolicyIntegrationTest.Companion.factory = LettuceConnectionFactory(configuration)
            GuestSearchAdmissionPolicyIntegrationTest.Companion.factory!!.afterPropertiesSet()
            GuestSearchAdmissionPolicyIntegrationTest.Companion.factory!!.start()
            GuestSearchAdmissionPolicyIntegrationTest.Companion.redis =
                StringRedisTemplate(GuestSearchAdmissionPolicyIntegrationTest.Companion.factory!!)
        }

        @AfterAll
        @JvmStatic
        fun disconnect() {
            if (GuestSearchAdmissionPolicyIntegrationTest.Companion.factory != null) GuestSearchAdmissionPolicyIntegrationTest.Companion.factory!!.destroy()
        }

        private fun environment(name: kotlin.String?, fallback: kotlin.String): kotlin.String {
            val value = java.lang.System.getenv(name)
            return if (value == null || value.isBlank()) fallback else value
        }
    }
}
