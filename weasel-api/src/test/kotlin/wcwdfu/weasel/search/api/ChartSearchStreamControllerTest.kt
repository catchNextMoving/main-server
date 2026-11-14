package wcwdfu.weasel.search.api

import java.util.UUID
import wcwdfu.weasel.search.service.ChartSearchQueryService
import wcwdfu.weasel.search.service.ChartSearchRedisEventPublisher
import wcwdfu.weasel.search.service.ChartSearchStreamConnectionRegistry
import wcwdfu.weasel.search.service.ChartSearchStreamService
import wcwdfu.weasel.search.service.SearchEngineAvailabilityService
import wcwdfu.weasel.search.service.ChartSearchThreadSnapshot

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import jakarta.servlet.AsyncEvent
import jakarta.servlet.AsyncListener
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.mock.web.MockAsyncContext
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import wcwdfu.weasel.chat.api.ChatApiExceptionHandler
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.api.response.ChartSearchStatusResponse
import wcwdfu.weasel.search.service.*
import wcwdfu.weasel.search.service.ChartSearchStreamConnectionRegistry.Lease
import wcwdfu.weasel.user.account.service.UserAccountService
import java.io.IOException
import java.util.*

@Tag("medium")
class ChartSearchStreamControllerTest {
    private val queries: ChartSearchQueryService =
        Mockito.mock<ChartSearchQueryService>(ChartSearchQueryService::class.java)
    private val registry: ChartSearchStreamConnectionRegistry =
        Mockito.mock<ChartSearchStreamConnectionRegistry>(ChartSearchStreamConnectionRegistry::class.java)
    private val streams = ChartSearchStreamService(
        queries,
        Mockito.mock<ChartSearchRedisEventPublisher>(ChartSearchRedisEventPublisher::class.java),
        registry,
        SimpleMeterRegistry(),
        1800000,
        3000
    )
    private val lease = Lease(1L, UUID.randomUUID(), UUID.randomUUID())
    private var mvc: MockMvc? = null

    @BeforeEach
    fun setUp() {
        val principal = DefaultOAuth2User(
            java.util.List.of<SimpleGrantedAuthority>(SimpleGrantedAuthority("ROLE_USER")),
            java.util.Map.of<String, Any?>("sub", "sub"),
            "sub"
        )
        SecurityContextHolder.getContext().setAuthentication(
            UsernamePasswordAuthenticationToken.authenticated(principal, null, principal.getAuthorities())
        )
        org.mockito.kotlin.whenever(queries.threadOwnerId("sub", 10L)).thenReturn(1L)
        org.mockito.kotlin.whenever(queries.threadSnapshot("sub", 10L))
            .thenReturn(ChartSearchThreadSnapshot(1L, mutableListOf<ChartSearchStatusResponse>()))
        org.mockito.kotlin.whenever(registry.acquire(1L, null)).thenReturn(lease)
        org.mockito.kotlin.whenever(registry.renew(org.mockito.kotlin.anyOrNull<Lease>())).thenReturn(true)
        mvc = MockMvcBuilders.standaloneSetup(
            ChartSearchController(
                queries,
                streams,
                Mockito.mock<UserAccountService>(UserAccountService::class.java),
                Mockito.mock<SearchEngineAvailabilityService>(SearchEngineAvailabilityService::class.java)
            )
        )
            .setControllerAdvice(ChatApiExceptionHandler())
            .setCustomArgumentResolvers(AuthenticationPrincipalArgumentResolver())
            .build()
    }

    @AfterEach
    fun tearDown() {
        streams.closeForShutdown()
        SecurityContextHolder.clearContext()
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun forwardsLastEventIdAndReturnsSnapshotWithTheSameReconnectIdentity() {
        org.mockito.kotlin.whenever(registry.acquire(1L, lease.eventId())).thenReturn(lease)

        val result = mvc!!.perform(
            MockMvcRequestBuilders.get("/api/v1/chart-search/stream")
                .param("threadId", "10").header("Last-Event-ID", lease.eventId())
                .accept(MediaType.TEXT_EVENT_STREAM)
        )
            .andExpect(MockMvcResultMatchers.status().isOk()).andExpect(MockMvcResultMatchers.request().asyncStarted())
            .andExpect(MockMvcResultMatchers.header().string("X-Accel-Buffering", "no")).andReturn()

        Assertions.assertThat(result.getResponse().getContentAsString())
            .contains("id:" + lease.eventId(), "event:connected", "event:snapshot")
        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry).acquire(1L, lease.eventId())
    }

    @ParameterizedTest
    @ValueSource(ints = [429, 503])
    @kotlin.Throws(Exception::class)
    fun returnsJsonAndRetryAfterEvenWhenTheClientAcceptsOnlySse(statusCode: Int) {
        val code =
            if (statusCode == 429) "ACCOUNT_SSE_CONNECTION_LIMIT_EXCEEDED" else "SSE_CONNECTION_REGISTRY_UNAVAILABLE"
        org.mockito.kotlin.whenever(registry.acquire(1L, null)).thenThrow(
            ChatApiException(
                HttpStatus.valueOf(statusCode), code, "Unavailable", java.util.Map.of<String, Any?>("retryAfterSeconds", 3L)
            )
        )

        mvc!!.perform(
            MockMvcRequestBuilders.get("/api/v1/chart-search/stream").param("threadId", "10")
                .accept(MediaType.TEXT_EVENT_STREAM)
        )
            .andExpect(MockMvcResultMatchers.status().`is`(statusCode))
            .andExpect(MockMvcResultMatchers.header().string("Retry-After", "3"))
            .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value(code))
            .andExpect(MockMvcResultMatchers.jsonPath("$.details.retryAfterSeconds").value(3))
    }

    @ParameterizedTest
    @ValueSource(strings = ["completion", "timeout", "error"])
    @kotlin.Throws(Exception::class)
    fun servletLifecycleCallbacksReleaseTheSlotExactlyOnce(callback: String) {
        val result = mvc!!.perform(MockMvcRequestBuilders.get("/api/v1/chart-search/stream").param("threadId", "10"))
            .andExpect(MockMvcResultMatchers.request().asyncStarted()).andReturn()
        val context = result.getRequest().getAsyncContext() as MockAsyncContext?
        val event = AsyncEvent(context, result.getRequest(), result.getResponse(), IOException("Disconnected"))
        for (listener in java.util.List.copyOf<AsyncListener>(context!!.getListeners())) {
            when (callback) {
                "completion" -> listener.onComplete(event)
                "timeout" -> listener.onTimeout(event)
                "error" -> listener.onError(event)
                else -> throw IllegalArgumentException(callback)
            }
        }

        streams.closeForShutdown()
        Mockito.verify<ChartSearchStreamConnectionRegistry>(registry, Mockito.times(1)).release(lease)
    }
}
