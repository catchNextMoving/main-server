package wcwdfu.weasel.global.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oauth2Login;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.security.test.web.servlet.response.SecurityMockMvcResultMatchers.unauthenticated;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import jakarta.servlet.http.Cookie;
import java.util.Objects;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.HandlerMapping;
import wcwdfu.weasel.admin.batch.api.AdminAuthenticationEntryPoint;
import wcwdfu.weasel.auth.api.AuthController;
import wcwdfu.weasel.auth.service.AuthMeService;
import wcwdfu.weasel.auth.service.CustomOAuth2UserService;
import wcwdfu.weasel.auth.service.CustomOidcUserService;
import wcwdfu.weasel.common.api.PublicController;
import wcwdfu.weasel.community.api.CommunityAuthenticationEntryPoint;
import wcwdfu.weasel.payment.api.PortOneWebhookController;
import wcwdfu.weasel.payment.api.response.PortOneWebhookResponse;
import wcwdfu.weasel.payment.service.PortOneWebhookService;
import wcwdfu.weasel.tradingjournal.api.TradingJournalAuthenticationEntryPoint;

@Tag("medium")
@ActiveProfiles("local")
@WebMvcTest(controllers = {AuthController.class, PublicController.class, PortOneWebhookController.class}, properties = {
    "app.monitoring.enabled=true", "app.monitoring.password=test-monitoring-password"
})
@ContextConfiguration(classes = {
    SecurityConfig.class,
    MonitoringSecurityConfig.class,
    SecurityConfigTest.MetricsController.class,
    FrontendProperties.class,
    AuthController.class,
    PublicController.class,
    PortOneWebhookController.class,
    TradingJournalAuthenticationEntryPoint.class
})
class SecurityConfigTest {

    private static final String CSRF_COOKIE_NAME = "XSRF-TOKEN";
    private static final String CSRF_HEADER_NAME = "X-XSRF-TOKEN";

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private CustomOAuth2UserService customOAuth2UserService;

    @MockitoBean
    private CustomOidcUserService customOidcUserService;

    @MockitoBean
    private AuthMeService authMeService;

    @MockitoBean
    private CommunityAuthenticationEntryPoint communityAuthenticationEntryPoint;

    @MockitoBean
    private AdminAuthenticationEntryPoint adminAuthenticationEntryPoint;

    @MockitoBean
    private PortOneWebhookService portOneWebhookService;

    @RestController
    static class MetricsController {
        @GetMapping("/actuator/prometheus")
        String metrics() {
            return "test_metric 1";
        }

        @GetMapping({"/actuator/health/liveness", "/actuator/health/readiness"})
        String health() {
            return "UP";
        }
    }

    @Test
    void monitoringRequiresDedicatedCredentials() throws Exception {
        mockMvc.perform(get("/actuator/prometheus")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/prometheus").with(httpBasic("prometheus", "wrong")))
            .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/actuator/prometheus").with(httpBasic("prometheus", "test-monitoring-password")))
            .andExpect(status().isOk())
            .andExpect(content().string("test_metric 1"))
            .andExpect(cookie().doesNotExist("JSESSIONID"));
    }

    @Test
    void monitoringCredentialsDoNotAuthenticateApplicationRequests() throws Exception {
        mockMvc.perform(get("/api/v1/private/test").with(httpBasic("prometheus", "test-monitoring-password")))
            .andExpect(unauthenticated());
    }

    @Test
    void applicationLoginDoesNotGrantMonitoringAccess() throws Exception {
        mockMvc.perform(get("/actuator/prometheus").with(oauth2Login()))
            .andExpect(status().isForbidden());
    }

    @Test
    void monitoringCredentialsCannotWriteToActuator() throws Exception {
        mockMvc.perform(post("/actuator/prometheus")
                .with(httpBasic("prometheus", "test-monitoring-password")))
            .andExpect(status().isForbidden());
    }

    @Test
    void deploymentHealthChecksRemainAccessibleWithoutCredentials() throws Exception {
        mockMvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk());
        mockMvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());
    }

    @Test
    void safeRequestIssuesSpaCsrfCookie() throws Exception {
        mockMvc.perform(get("/api/v1/public/ping"))
            .andExpect(status().isOk())
            .andExpect(cookie().exists(CSRF_COOKIE_NAME));
    }

    @Test
    void currentUserEndpointReturnsUnauthorizedThroughControllerWhenLoggedOut() throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/auth/me"))
            .andExpect(status().isUnauthorized())
            .andReturn();

        assertThat(result.getRequest().getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE))
            .isEqualTo("/api/v1/auth/me");
    }

    @Test
    void logoutRejectsRequestWithoutCsrfToken() throws Exception {
        mockMvc.perform(post("/api/v1/auth/logout").with(oauth2Login()))
            .andExpect(status().isForbidden());
    }

    @Test
    void logoutAcceptsCookieAndHeaderCsrfToken() throws Exception {
        MvcResult tokenResponse = mockMvc.perform(get("/api/v1/public/ping"))
            .andExpect(status().isOk())
            .andReturn();
        Cookie csrfCookie = Objects.requireNonNull(tokenResponse.getResponse().getCookie(CSRF_COOKIE_NAME));

        mockMvc.perform(post("/api/v1/auth/logout")
                .with(oauth2Login())
                .cookie(csrfCookie)
                .header(CSRF_HEADER_NAME, csrfCookie.getValue()))
            .andExpect(status().isNoContent());
    }

    @Test
    void portOneWebhookDoesNotRequireCsrfToken() throws Exception {
        when(portOneWebhookService.handle(eq("{}"), any(HttpHeaders.class)))
            .thenReturn(new PortOneWebhookResponse(true, false, true, "event-1", "payment-1"));

        mockMvc.perform(post("/api/v1/payments/portone/webhook")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}"))
            .andExpect(status().isOk());
    }

    @Test
    void tradingJournalReturnsJsonWhenAuthenticationIsMissing() throws Exception {
        mockMvc.perform(get("/api/v1/trading-journal/episodes"))
            .andExpect(status().isUnauthorized())
            .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
            .andExpect(jsonPath("$.code").value("TRADING_AUTHENTICATION_REQUIRED"));
    }
}
