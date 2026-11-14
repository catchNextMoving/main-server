package wcwdfu.weasel.admin.user.api

import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserPage
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserStatistics
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserSummary

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.core.MethodParameter
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders
import org.springframework.test.web.servlet.result.MockMvcResultMatchers
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.bind.support.WebDataBinderFactory
import org.springframework.web.context.request.NativeWebRequest
import org.springframework.web.method.support.HandlerMethodArgumentResolver
import org.springframework.web.method.support.ModelAndViewContainer
import wcwdfu.weasel.admin.batch.service.AdminActorResolver
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.*
import wcwdfu.weasel.admin.user.service.AdminUserDirectoryService
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier
import wcwdfu.weasel.user.account.domain.AccountTier
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.domain.UserStatus
import wcwdfu.weasel.user.account.service.UserAccountService
import java.time.Instant

@Tag("medium")
class AdminUserDirectoryControllerContractTest {
    @Test
    @kotlin.Throws(Exception::class)
    fun adminReceivesTheExactUserTierPageContract() {
        val fixture = fixture(UserRole.ADMIN, principal("admin-sub"))
        org.mockito.kotlin.whenever(fixture.directory!!.users("kim", 2, 20, null, null)).thenReturn(
            UserPage(
                java.util.List.of<UserSummary>(
                    UserSummary(
                        7L, "user@example.com", "nickname", "Kim", UserRole.USER,
                        AccountTier.PAID, JournalTier.FREE, UserStatus.ACTIVE,
                        Instant.parse("2026-09-21T03:00:00Z"), Instant.parse("2026-09-28T03:00:00Z"),
                        11, 2, 3
                    )
                ),
                2, 20, 21, 2, true, false
            )
        )

        fixture.mvc!!.perform(
            MockMvcRequestBuilders.get("/api/v1/admin/users")
                .queryParam("query", "kim")
                .queryParam("page", "2")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].userId").value(7))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].email").value("user@example.com"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].nickname").value("nickname"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].name").value("Kim"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].role").value("USER"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].searchAccountTier").value("PAID"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].effectiveJournalTier").value("FREE"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].status").value("ACTIVE"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].createdAt").value("2026-09-21T03:00:00Z"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].lastLoginAt").value("2026-09-28T03:00:00Z"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].searchRequestCount").value(11))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].communityPostCount").value(2))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].communityCommentCount").value(3))
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].googleSub").doesNotExist())
            .andExpect(MockMvcResultMatchers.jsonPath("$.items[0].contactPhoneE164").doesNotExist())
            .andExpect(MockMvcResultMatchers.jsonPath("$.page").value(2))
            .andExpect(MockMvcResultMatchers.jsonPath("$.size").value(20))
            .andExpect(MockMvcResultMatchers.jsonPath("$.totalItems").value(21))
            .andExpect(MockMvcResultMatchers.jsonPath("$.totalPages").value(2))
            .andExpect(MockMvcResultMatchers.jsonPath("$.hasPrevious").value(true))
            .andExpect(MockMvcResultMatchers.jsonPath("$.hasNext").value(false))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun nonAdminReceivesForbidden() {
        val fixture = fixture(UserRole.USER, principal("user-sub"))

        fixture.mvc!!.perform(MockMvcRequestBuilders.get("/api/v1/admin/users"))
            .andExpect(MockMvcResultMatchers.status().isForbidden())
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("ADMIN_PERMISSION_REQUIRED"))
        fixture.mvc.perform(MockMvcRequestBuilders.get("/api/v1/admin/users/statistics"))
            .andExpect(MockMvcResultMatchers.status().isForbidden())
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("ADMIN_PERMISSION_REQUIRED"))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun missingPrincipalReceivesUnauthorized() {
        val fixture = fixture(UserRole.ADMIN, null)

        fixture.mvc!!.perform(MockMvcRequestBuilders.get("/api/v1/admin/users"))
            .andExpect(MockMvcResultMatchers.status().isUnauthorized())
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("ADMIN_AUTHENTICATION_REQUIRED"))
        fixture.mvc.perform(MockMvcRequestBuilders.get("/api/v1/admin/users/statistics"))
            .andExpect(MockMvcResultMatchers.status().isUnauthorized())
            .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("ADMIN_AUTHENTICATION_REQUIRED"))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun adminReceivesGlobalRollingLoginAndSignupStatistics() {
        val fixture = fixture(UserRole.ADMIN, principal("admin-sub"))
        org.mockito.kotlin.whenever(fixture.directory!!.statistics()).thenReturn(
            UserStatistics(
                Instant.parse("2026-09-28T03:00:00Z"), 12, 25, 4, 100
            )
        )

        fixture.mvc!!.perform(MockMvcRequestBuilders.get("/api/v1/admin/users/statistics"))
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.asOf").value("2026-09-28T03:00:00Z"))
            .andExpect(MockMvcResultMatchers.jsonPath("$.loginUserCountLast7Days").value(12))
            .andExpect(MockMvcResultMatchers.jsonPath("$.loginUserCountLast30Days").value(25))
            .andExpect(MockMvcResultMatchers.jsonPath("$.newUserCountLast7Days").value(4))
            .andExpect(MockMvcResultMatchers.jsonPath("$.totalUserCount").value(100))
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun loginPeriodAcceptsUtcAndOffsetInstantsAndPreservesFilteredPagination() {
        val fixture = fixture(UserRole.ADMIN, principal("admin-sub"))
        val from = Instant.parse("2026-09-21T03:00:00Z")
        val to = Instant.parse("2026-09-28T03:00:00Z")
        org.mockito.kotlin.whenever(fixture.directory!!.users("kim", 2, 20, from, to))
            .thenReturn(UserPage(mutableListOf<UserSummary>(), 2, 20, 21, 2, true, false))

        fixture.mvc!!.perform(
            MockMvcRequestBuilders.get("/api/v1/admin/users")
                .queryParam("query", "kim").queryParam("page", "2")
                .queryParam("lastLoginFrom", "2026-09-21T12:00:00+09:00")
                .queryParam("lastLoginTo", "2026-09-28T03:00:00Z")
        )
            .andExpect(MockMvcResultMatchers.status().isOk())
            .andExpect(MockMvcResultMatchers.jsonPath("$.totalItems").value(21))
            .andExpect(MockMvcResultMatchers.jsonPath("$.totalPages").value(2))
        Mockito.verify<AdminUserDirectoryService>(fixture.directory).users("kim", 2, 20, from, to)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun invalidOrTimezoneFreeLoginTimestampsReturnTheAdminErrorContract() {
        val fixture = fixture(UserRole.ADMIN, principal("admin-sub"))
        for (value in mutableListOf<String>("not-a-date", "2026-09-21T03:00:00")) {
            fixture.mvc!!.perform(MockMvcRequestBuilders.get("/api/v1/admin/users").queryParam("lastLoginFrom", value))
                .andExpect(MockMvcResultMatchers.status().isBadRequest())
                .andExpect(MockMvcResultMatchers.jsonPath("$.code").value("ADMIN_USER_INVALID_REQUEST"))
                .andExpect(MockMvcResultMatchers.jsonPath("$.details.parameter").value("lastLoginFrom"))
        }
        fixture.mvc!!.perform(MockMvcRequestBuilders.get("/api/v1/admin/users").queryParam("lastLoginTo", "not-a-date"))
            .andExpect(MockMvcResultMatchers.status().isBadRequest())
            .andExpect(MockMvcResultMatchers.jsonPath("$.details.parameter").value("lastLoginTo"))
        Mockito.verifyNoInteractions(fixture.directory)
    }

    private fun fixture(actorRole: UserRole?, principal: OAuth2User?): Fixture {
        val accounts: UserAccountService = Mockito.mock<UserAccountService>(UserAccountService::class.java)
        val actor: UserAccount = Mockito.mock<UserAccount>(UserAccount::class.java)
        org.mockito.kotlin.whenever(accounts.getByGoogleSubOrThrow(org.mockito.kotlin.anyOrNull<String>())).thenReturn(actor)
        org.mockito.kotlin.whenever(actor.role).thenReturn(actorRole)
        val directory: AdminUserDirectoryService? =
            Mockito.mock<AdminUserDirectoryService>(AdminUserDirectoryService::class.java)
        val controller = AdminUserDirectoryController(
            AdminActorResolver(accounts), directory!!
        )
        val mvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(AdminUserDirectoryApiExceptionHandler())
            .setCustomArgumentResolvers(PrincipalResolver(principal))
            .build()
        return Fixture(mvc, directory)
    }

    private fun principal(sub: String?): OAuth2User {
        val principal: OAuth2User = Mockito.mock<OAuth2User>(OAuth2User::class.java)
        org.mockito.kotlin.whenever(principal.getAttribute<String>("sub")).thenReturn(sub)
        return principal
    }

    @kotlin.jvm.JvmRecord
    private data class Fixture(val mvc: MockMvc?, val directory: AdminUserDirectoryService?)

    private class PrincipalResolver
        (private val principal: OAuth2User?) : HandlerMethodArgumentResolver {
        override fun supportsParameter(parameter: MethodParameter): Boolean {
            return parameter.hasParameterAnnotation<AuthenticationPrincipal>(AuthenticationPrincipal::class.java)
        }

        override fun resolveArgument(
            parameter: MethodParameter,
            container: ModelAndViewContainer?,
            request: NativeWebRequest,
            binderFactory: WebDataBinderFactory?
        ): Any? { return principal }
    }
}
