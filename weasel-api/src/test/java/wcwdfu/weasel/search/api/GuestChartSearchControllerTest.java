package wcwdfu.weasel.search.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import wcwdfu.weasel.admin.batch.api.AdminAuthenticationEntryPoint;
import wcwdfu.weasel.auth.service.CustomOAuth2UserService;
import wcwdfu.weasel.auth.service.CustomOidcUserService;
import wcwdfu.weasel.chat.api.ChatApiExceptionHandler;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.community.api.CommunityAuthenticationEntryPoint;
import wcwdfu.weasel.global.config.FrontendProperties;
import wcwdfu.weasel.global.config.SecurityConfig;
import wcwdfu.weasel.search.api.response.GuestChartSearchResponse;
import wcwdfu.weasel.search.config.GuestSearchProperties;
import wcwdfu.weasel.search.service.GuestChartSearchService;
import wcwdfu.weasel.search.service.GuestSearchIdentity;
import wcwdfu.weasel.tradingjournal.api.TradingJournalAuthenticationEntryPoint;

@Tag("medium")
@ActiveProfiles("local")
@WebMvcTest(controllers = GuestChartSearchController.class)
@ContextConfiguration(classes = {SecurityConfig.class, FrontendProperties.class, GuestSearchProperties.class,
    GuestSearchIdentity.class, GuestChartSearchController.class, ChatApiExceptionHandler.class,
    GuestChartSearchExceptionHandler.class, TradingJournalAuthenticationEntryPoint.class,
    CommunityAuthenticationEntryPoint.class, AdminAuthenticationEntryPoint.class})
class GuestChartSearchControllerTest {
    @Autowired private MockMvc mvc;
    @MockitoBean private GuestChartSearchService search;
    @MockitoBean private CustomOAuth2UserService oauth;
    @MockitoBean private CustomOidcUserService oidc;

    @Test
    void initializesGuestCookieAndCsrfWithoutAnAccountOrHttpSession() throws Exception {
        var result = session();
        assertThat(result.getRequest().getSession(false)).isNull();
        mvc.perform(get("/api/v1/public/chart-search/session").cookie(result.getResponse().getCookie("WEASEL_GUEST")))
            .andExpect(status().isOk()).andExpect(cookie().doesNotExist("WEASEL_GUEST"));
        verifyNoInteractions(search);
    }

    @Test
    void anonymousMultipartSearchAcceptsGuestCookieAndActualSpaCsrfToken() throws Exception {
        var initialized = session();
        when(search.search(any(), any())).thenReturn(new GuestChartSearchResponse("guest-test", "NOT_FOUND", null,
            Map.of("resultCount", 0, "results", List.of()), null, List.of(), List.of()));
        Cookie csrf = initialized.getResponse().getCookie("XSRF-TOKEN");
        mvc.perform(multipart("/api/v1/public/chart-search").file(image())
                .cookie(initialized.getResponse().getCookies()).header("X-XSRF-TOKEN", csrf.getValue()))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.status").value("NOT_FOUND"))
            .andExpect(jsonPath("$.threadId").doesNotExist())
            .andExpect(jsonPath("$.resultSet.resultCount").value(0));
    }

    @Test
    void missingCsrfIsRejectedBeforeSearchExecution() throws Exception {
        var initialized = session();
        mvc.perform(multipart("/api/v1/public/chart-search").file(image()).cookie(initialized.getResponse().getCookies()))
            .andExpect(status().isForbidden());
        verifyNoInteractions(search);
    }

    @Test
    void missingGuestCookieReturnsAnActionableError() throws Exception {
        var initialized = session();
        Cookie csrf = initialized.getResponse().getCookie("XSRF-TOKEN");
        mvc.perform(multipart("/api/v1/public/chart-search").file(image()).cookie(csrf)
                .header("X-XSRF-TOKEN", csrf.getValue()))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("GUEST_SEARCH_SESSION_REQUIRED"));
        verifyNoInteractions(search);
    }

    @Test
    void quotaErrorIncludesRetryAfterAndIsNotCacheable() throws Exception {
        var initialized = session();
        Cookie csrf = initialized.getResponse().getCookie("XSRF-TOKEN");
        when(search.search(any(), any())).thenThrow(new ChatApiException(HttpStatus.TOO_MANY_REQUESTS,
            "GUEST_SEARCH_RATE_LIMIT_EXCEEDED", "limit", Map.of("retryAfterSeconds", 42L)));
        mvc.perform(multipart("/api/v1/public/chart-search").file(image()).cookie(initialized.getResponse().getCookies())
                .header("X-XSRF-TOKEN", csrf.getValue()))
            .andExpect(status().isTooManyRequests()).andExpect(header().string("Retry-After", "42"))
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.code").value("GUEST_SEARCH_RATE_LIMIT_EXCEEDED"));
    }

    @Test
    void missingImageReturnsJsonWithoutCallingSearch() throws Exception {
        var initialized = session();
        Cookie csrf = initialized.getResponse().getCookie("XSRF-TOKEN");
        mvc.perform(multipart("/api/v1/public/chart-search").cookie(initialized.getResponse().getCookies())
                .header("X-XSRF-TOKEN", csrf.getValue()))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(search);
    }

    @Test
    void existingMemberSearchAndHistoryStillRequireAuthentication() throws Exception {
        mvc.perform(get("/api/v1/chart-search/requests/1")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/chat/threads")).andExpect(status().isUnauthorized());
        verifyNoInteractions(search);
    }

    @Test
    void multipleImagesAreRejectedBeforeSearchExecution() throws Exception {
        var initialized = session();
        Cookie csrf = initialized.getResponse().getCookie("XSRF-TOKEN");
        mvc.perform(multipart("/api/v1/public/chart-search").file(image()).file(image())
                .cookie(initialized.getResponse().getCookies()).header("X-XSRF-TOKEN", csrf.getValue()))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_REQUEST"));
        verifyNoInteractions(search);
    }

    private MvcResult session() throws Exception {
        return mvc.perform(get("/api/v1/public/chart-search/session"))
            .andExpect(status().isOk()).andExpect(cookie().exists("WEASEL_GUEST"))
            .andExpect(cookie().httpOnly("WEASEL_GUEST", true)).andExpect(cookie().exists("XSRF-TOKEN"))
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.cookieMaxRequests").value(10)).andExpect(jsonPath("$.ipMaxRequests").value(10))
            .andExpect(jsonPath("$.windowSeconds").value(3600)).andReturn();
    }

    private MockMultipartFile image() { return new MockMultipartFile("image", "chart.png", "image/png", new byte[]{1}); }
}
