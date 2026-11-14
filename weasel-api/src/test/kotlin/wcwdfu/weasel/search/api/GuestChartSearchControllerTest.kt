package wcwdfu.weasel.search.api

import jakarta.servlet.http.HttpSession
import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest
import org.springframework.http.HttpStatus
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.ContextConfiguration
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import org.springframework.web.multipart.MultipartFile
import wcwdfu.weasel.admin.batch.api.AdminAuthenticationEntryPoint
import wcwdfu.weasel.auth.service.CustomOAuth2UserService
import wcwdfu.weasel.auth.service.CustomOidcUserService
import wcwdfu.weasel.chat.api.ChatApiExceptionHandler
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.community.api.CommunityAuthenticationEntryPoint
import wcwdfu.weasel.global.config.FrontendProperties
import wcwdfu.weasel.global.config.SecurityConfig
import wcwdfu.weasel.search.api.response.GuestChartSearchResponse
import wcwdfu.weasel.search.config.GuestSearchProperties
import wcwdfu.weasel.search.service.GuestChartSearchService
import wcwdfu.weasel.search.service.GuestSearchIdentity
import wcwdfu.weasel.tradingjournal.api.TradingJournalAuthenticationEntryPoint

@Tag("medium")
@ActiveProfiles("local")
@WebMvcTest(controllers = [GuestChartSearchController::class])
@ContextConfiguration(
    classes = [SecurityConfig::class, FrontendProperties::class, GuestSearchProperties::class, GuestSearchIdentity::class, GuestChartSearchController::class, ChatApiExceptionHandler::class, GuestChartSearchExceptionHandler::class, TradingJournalAuthenticationEntryPoint::class, CommunityAuthenticationEntryPoint::class, AdminAuthenticationEntryPoint::class]
)
class GuestChartSearchControllerTest {
    @Autowired
    private lateinit var mvc: MockMvc

    @MockitoBean
    private lateinit var search: GuestChartSearchService

    @MockitoBean
    private lateinit var oauth: CustomOAuth2UserService

    @MockitoBean
    private lateinit var oidc: CustomOidcUserService

    @Test
    @kotlin.Throws(Exception::class)
    fun initializesGuestCookieAndCsrfWithoutAnAccountOrHttpSession() {
        val result = session()
        Assertions.assertThat<HttpSession?>(result.getRequest().getSession(false)).isNull()
        mvc.perform(
            MockMvcRequestBuilders.get("/api/v1/public/chart-search/session")
                .cookie(result.getResponse().getCookie("WEASEL_GUEST")!!)
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.cookie().doesNotExist("WEASEL_GUEST"))
        Mockito.verifyNoInteractions(search)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun anonymousMultipartSearchAcceptsGuestCookieAndActualSpaCsrfToken() {
        val initialized = session()
        org.mockito.kotlin.whenever(
            search.search(
                org.mockito.kotlin.anyOrNull<GuestSearchIdentity.Identity>(),
                org.mockito.kotlin.anyOrNull<MultipartFile>()
            )
        ).thenReturn(
            GuestChartSearchResponse(
                "guest-test",
                "NOT_FOUND",
                null,
                java.util.Map.of<String, Any?>("resultCount", 0, "results", mutableListOf<Any>()),
                null,
                mutableListOf<String>(),
                mutableListOf<MutableMap<String, Any?>>()
            )
        )
        val csrf = initialized.getResponse().getCookie("XSRF-TOKEN")
        mvc.perform(
            MockMvcRequestBuilders.multipart("/api/v1/public/chart-search").file(image())
                .cookie(*initialized.getResponse().getCookies()).header("X-XSRF-TOKEN", csrf!!.getValue())
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.header().string("Cache-Control", "no-store"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.status").value("NOT_FOUND"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.threadId").doesNotExist())
            .andExpect(MockMvcResultMatchers.jsonPath("$.resultSet.resultCount").value(0))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun missingCsrfIsRejectedBeforeSearchExecution() {
        val initialized = session()
        mvc.perform(
            MockMvcRequestBuilders.multipart("/api/v1/public/chart-search").file(image())
                .cookie(*initialized.getResponse().getCookies())
        )
            .andExpect(MockMvcResultMatchers.status().isForbidden())
        Mockito.verifyNoInteractions(search)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun missingGuestCookieReturnsAnActionableError() {
        val initialized = session()
        val csrf = initialized.getResponse().getCookie("XSRF-TOKEN")
        mvc.perform(
            MockMvcRequestBuilders.multipart("/api/v1/public/chart-search").file(image()).cookie(csrf!!)
                .header("X-XSRF-TOKEN", csrf.getValue())
        )
            .andExpect(MockMvcResultMatchers.status().isBadRequest())
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("GUEST_SEARCH_SESSION_REQUIRED"))
        Mockito.verifyNoInteractions(search)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun quotaErrorIncludesRetryAfterAndIsNotCacheable() {
        val initialized = session()
        val csrf = initialized.getResponse().getCookie("XSRF-TOKEN")
        org.mockito.kotlin.whenever(
            search.search(
                org.mockito.kotlin.anyOrNull<GuestSearchIdentity.Identity>(),
                org.mockito.kotlin.anyOrNull<MultipartFile>()
            )
        ).thenThrow(
            ChatApiException(
                HttpStatus.TOO_MANY_REQUESTS,
                "GUEST_SEARCH_RATE_LIMIT_EXCEEDED", "limit", java.util.Map.of<String, Any?>("retryAfterSeconds", 42L)
            )
        )
        mvc.perform(
            MockMvcRequestBuilders.multipart("/api/v1/public/chart-search").file(image())
                .cookie(*initialized.getResponse().getCookies())
                .header("X-XSRF-TOKEN", csrf!!.getValue())
        )
            .andExpect(MockMvcResultMatchers.status().isTooManyRequests())
            .andExpect(MockMvcResultMatchers.header().string("Retry-After", "42"))
            .andExpect(MockMvcResultMatchers.header().string("Cache-Control", "no-store"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("GUEST_SEARCH_RATE_LIMIT_EXCEEDED"))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun missingImageReturnsJsonWithoutCallingSearch() {
        val initialized = session()
        val csrf = initialized.getResponse().getCookie("XSRF-TOKEN")
        mvc.perform(
            MockMvcRequestBuilders.multipart("/api/v1/public/chart-search")
                .cookie(*initialized.getResponse().getCookies())
                .header("X-XSRF-TOKEN", csrf!!.getValue())
        )
            .andExpect(MockMvcResultMatchers.status().isBadRequest())
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("INVALID_REQUEST"))
        Mockito.verifyNoInteractions(search)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun existingMemberSearchAndHistoryStillRequireAuthentication() {
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/chart-search/requests/1"))
            .andExpect(MockMvcResultMatchers.status().isUnauthorized())
        mvc.perform(MockMvcRequestBuilders.get("/api/v1/chat/threads"))
            .andExpect(MockMvcResultMatchers.status().isUnauthorized())
        Mockito.verifyNoInteractions(search)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun multipleImagesAreRejectedBeforeSearchExecution() {
        val initialized = session()
        val csrf = initialized.getResponse().getCookie("XSRF-TOKEN")
        mvc.perform(
            MockMvcRequestBuilders.multipart("/api/v1/public/chart-search").file(image()).file(image())
                .cookie(*initialized.getResponse().getCookies()).header("X-XSRF-TOKEN", csrf!!.getValue())
        )
            .andExpect(MockMvcResultMatchers.status().isBadRequest())
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("INVALID_REQUEST"))
        Mockito.verifyNoInteractions(search)
    }

    @kotlin.Throws(Exception::class)
    private fun session(): MvcResult {
        return mvc.perform(MockMvcRequestBuilders.get("/api/v1/public/chart-search/session"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.cookie().exists("WEASEL_GUEST"))
            .andExpect(MockMvcResultMatchers.cookie().httpOnly("WEASEL_GUEST", true))
            .andExpect(MockMvcResultMatchers.cookie().exists("XSRF-TOKEN"))
            .andExpect(MockMvcResultMatchers.header().string("Cache-Control", "no-store"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.cookieMaxRequests").value(10))
            .andExpect(MockMvcResultMatchers.jsonPath("$.ipMaxRequests").value(10))
            .andExpect(MockMvcResultMatchers.jsonPath("$.windowSeconds").value(3600)).andReturn()
    }

    private fun image(): MockMultipartFile {
        return MockMultipartFile("image", "chart.png", "image/png", byteArrayOf(1))
    }
}
