package wcwdfu.weasel.global.config

import java.util.Objects

import jakarta.servlet.http.Cookie
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
import org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.HandlerMapping
import wcwdfu.weasel.admin.batch.api.AdminAuthenticationEntryPoint
import wcwdfu.weasel.auth.api.AuthController
import wcwdfu.weasel.auth.service.AuthMeService
import wcwdfu.weasel.auth.service.CustomOAuth2UserService
import wcwdfu.weasel.auth.service.CustomOidcUserService
import wcwdfu.weasel.common.api.PublicController
import wcwdfu.weasel.community.api.CommunityAuthenticationEntryPoint
import wcwdfu.weasel.global.config.SecurityConfigTest.MetricsController
import wcwdfu.weasel.payment.api.PortOneWebhookController
import wcwdfu.weasel.payment.api.response.PortOneWebhookResponse
import wcwdfu.weasel.payment.service.PortOneWebhookService
import wcwdfu.weasel.tradingjournal.api.TradingJournalAuthenticationEntryPoint
import java.util.*

@Tag("medium")
@ActiveProfiles("local")
@WebMvcTest(
    controllers = [AuthController::class, PublicController::class, PortOneWebhookController::class],
    properties = ["app.monitoring.enabled=true", "app.monitoring.password=test-monitoring-password"
    ]
)
@ContextConfiguration(
    classes = [SecurityConfig::class, MonitoringSecurityConfig::class, MetricsController::class, FrontendProperties::class, AuthController::class, PublicController::class, PortOneWebhookController::class, TradingJournalAuthenticationEntryPoint::class
    ]
)
open class SecurityConfigTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @MockitoBean
    private lateinit var customOAuth2UserService: CustomOAuth2UserService

    @MockitoBean
    private lateinit var customOidcUserService: CustomOidcUserService

    @MockitoBean
    private lateinit var authMeService: AuthMeService

    @MockitoBean
    private lateinit var communityAuthenticationEntryPoint: CommunityAuthenticationEntryPoint

    @MockitoBean
    private lateinit var adminAuthenticationEntryPoint: AdminAuthenticationEntryPoint

    @MockitoBean
    private lateinit var portOneWebhookService: PortOneWebhookService

    @RestController
    class MetricsController {
        @GetMapping("/actuator/prometheus")
        fun metrics(): String { return "test_metric 1" }

        @GetMapping(value = ["/actuator/health/liveness", "/actuator/health/readiness"])
        fun health(): String { return "UP" }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun monitoringRequiresDedicatedCredentials() {
        mockMvc.perform(MockMvcRequestBuilders.get("/actuator/prometheus"))
            .andExpect(MockMvcResultMatchers.status().isUnauthorized())
        mockMvc.perform(
            MockMvcRequestBuilders.get("/actuator/prometheus")
                .with(SecurityMockMvcRequestPostProcessors.httpBasic("prometheus", "wrong"))
        )
            .andExpect(MockMvcResultMatchers.status().isUnauthorized())
        mockMvc.perform(
            MockMvcRequestBuilders.get("/actuator/prometheus")
                .with(SecurityMockMvcRequestPostProcessors.httpBasic("prometheus", "test-monitoring-password"))
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.content().string("test_metric 1"))
            .andExpect(MockMvcResultMatchers.cookie().doesNotExist("JSESSIONID"))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun monitoringCredentialsDoNotAuthenticateApplicationRequests() {
        mockMvc.perform(
            MockMvcRequestBuilders.get("/api/v1/private/test")
                .with(SecurityMockMvcRequestPostProcessors.httpBasic("prometheus", "test-monitoring-password"))
        )
            .andExpect(SecurityMockMvcResultMatchers.unauthenticated())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun applicationLoginDoesNotGrantMonitoringAccess() {
        mockMvc.perform(
            MockMvcRequestBuilders.get("/actuator/prometheus").with(SecurityMockMvcRequestPostProcessors.oauth2Login())
        )
            .andExpect(MockMvcResultMatchers.status().isForbidden())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun monitoringCredentialsCannotWriteToActuator() {
        mockMvc.perform(
            MockMvcRequestBuilders.post("/actuator/prometheus")
                .with(SecurityMockMvcRequestPostProcessors.httpBasic("prometheus", "test-monitoring-password"))
        )
            .andExpect(MockMvcResultMatchers.status().isForbidden())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun deploymentHealthChecksRemainAccessibleWithoutCredentials() {
        mockMvc.perform(MockMvcRequestBuilders.get("/actuator/health/liveness"))
            .andExpect(MockMvcResultMatchers.status().isOk())
        mockMvc.perform(MockMvcRequestBuilders.get("/actuator/health/readiness"))
            .andExpect(MockMvcResultMatchers.status().isOk())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun safeRequestIssuesSpaCsrfCookie() {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/public/ping"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.cookie().exists(CSRF_COOKIE_NAME))
    }

    @Test
    fun currentUserEndpointReturnsUnauthorizedThroughControllerWhenLoggedOut() {
        val result = mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/auth/me"))
            .andExpect(MockMvcResultMatchers.status().isUnauthorized())
            .andReturn()

        assertThat(result.request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE))
            .isEqualTo("/api/v1/auth/me")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun logoutRejectsRequestWithoutCsrfToken() {
        mockMvc.perform(
            MockMvcRequestBuilders.post("/api/v1/auth/logout").with(SecurityMockMvcRequestPostProcessors.oauth2Login())
        )
            .andExpect(MockMvcResultMatchers.status().isForbidden())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun logoutAcceptsCookieAndHeaderCsrfToken() {
        val tokenResponse = mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/public/ping"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andReturn()
        val csrfCookie = Objects.requireNonNull<Cookie?>(tokenResponse.getResponse().getCookie(CSRF_COOKIE_NAME))

        mockMvc.perform(
            MockMvcRequestBuilders.post("/api/v1/auth/logout")
                .with(SecurityMockMvcRequestPostProcessors.oauth2Login())
                .cookie(csrfCookie)
                .header(CSRF_HEADER_NAME, csrfCookie.getValue())
        )
            .andExpect(MockMvcResultMatchers.status().isNoContent())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun portOneWebhookDoesNotRequireCsrfToken() {
        org.mockito.kotlin.whenever(
            portOneWebhookService.handle(
                org.mockito.kotlin.eq("{}"), org.mockito.kotlin.any<HttpHeaders>()
            )
        )
            .thenReturn(PortOneWebhookResponse(true, false, true, "event-1", "payment-1"))

        mockMvc.perform(
            MockMvcRequestBuilders.post("/api/v1/payments/portone/webhook")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun tradingJournalReturnsJsonWhenAuthenticationIsMissing() {
        mockMvc.perform(MockMvcRequestBuilders.get("/api/v1/trading-journal/episodes"))
            .andExpect(MockMvcResultMatchers.status().isUnauthorized())
            .andExpect(MockMvcResultMatchers.content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("TRADING_AUTHENTICATION_REQUIRED"))
    }

    companion object {
        private const val CSRF_COOKIE_NAME = "XSRF-TOKEN"
        private const val CSRF_HEADER_NAME = "X-XSRF-TOKEN"
    }
}
