package wcwdfu.weasel.admin.user.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import wcwdfu.weasel.admin.batch.service.AdminActorResolver;
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserPage;
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserStatistics;
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserSummary;
import wcwdfu.weasel.admin.user.service.AdminUserDirectoryService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;
import wcwdfu.weasel.user.account.domain.AccountTier;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.domain.UserStatus;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Tag("medium")
class AdminUserDirectoryControllerContractTest {

    @Test
    void adminReceivesTheExactUserTierPageContract() throws Exception {
        Fixture fixture = fixture(UserRole.ADMIN, principal("admin-sub"));
        when(fixture.directory.users("kim", 2, 20, null, null)).thenReturn(new UserPage(
            List.of(new UserSummary(
                7L, "user@example.com", "nickname", "Kim", UserRole.USER,
                AccountTier.PAID, JournalTier.FREE, UserStatus.ACTIVE,
                Instant.parse("2026-09-21T03:00:00Z"), Instant.parse("2026-09-28T03:00:00Z"),
                11, 2, 3
            )),
            2, 20, 21, 2, true, false
        ));

        fixture.mvc.perform(get("/api/v1/admin/users")
                .queryParam("query", "kim")
                .queryParam("page", "2"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].userId").value(7))
            .andExpect(jsonPath("$.items[0].email").value("user@example.com"))
            .andExpect(jsonPath("$.items[0].nickname").value("nickname"))
            .andExpect(jsonPath("$.items[0].name").value("Kim"))
            .andExpect(jsonPath("$.items[0].role").value("USER"))
            .andExpect(jsonPath("$.items[0].searchAccountTier").value("PAID"))
            .andExpect(jsonPath("$.items[0].effectiveJournalTier").value("FREE"))
            .andExpect(jsonPath("$.items[0].status").value("ACTIVE"))
            .andExpect(jsonPath("$.items[0].createdAt").value("2026-09-21T03:00:00Z"))
            .andExpect(jsonPath("$.items[0].lastLoginAt").value("2026-09-28T03:00:00Z"))
            .andExpect(jsonPath("$.items[0].searchRequestCount").value(11))
            .andExpect(jsonPath("$.items[0].communityPostCount").value(2))
            .andExpect(jsonPath("$.items[0].communityCommentCount").value(3))
            .andExpect(jsonPath("$.items[0].googleSub").doesNotExist())
            .andExpect(jsonPath("$.items[0].contactPhoneE164").doesNotExist())
            .andExpect(jsonPath("$.page").value(2))
            .andExpect(jsonPath("$.size").value(20))
            .andExpect(jsonPath("$.totalItems").value(21))
            .andExpect(jsonPath("$.totalPages").value(2))
            .andExpect(jsonPath("$.hasPrevious").value(true))
            .andExpect(jsonPath("$.hasNext").value(false));
    }

    @Test
    void nonAdminReceivesForbidden() throws Exception {
        Fixture fixture = fixture(UserRole.USER, principal("user-sub"));

        fixture.mvc.perform(get("/api/v1/admin/users"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("ADMIN_PERMISSION_REQUIRED"));
        fixture.mvc.perform(get("/api/v1/admin/users/statistics"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value("ADMIN_PERMISSION_REQUIRED"));
    }

    @Test
    void missingPrincipalReceivesUnauthorized() throws Exception {
        Fixture fixture = fixture(UserRole.ADMIN, null);

        fixture.mvc.perform(get("/api/v1/admin/users"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("ADMIN_AUTHENTICATION_REQUIRED"));
        fixture.mvc.perform(get("/api/v1/admin/users/statistics"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("ADMIN_AUTHENTICATION_REQUIRED"));
    }

    @Test
    void adminReceivesGlobalRollingLoginAndSignupStatistics() throws Exception {
        Fixture fixture = fixture(UserRole.ADMIN, principal("admin-sub"));
        when(fixture.directory.statistics()).thenReturn(new UserStatistics(
            Instant.parse("2026-09-28T03:00:00Z"), 12, 25, 4, 100
        ));

        fixture.mvc.perform(get("/api/v1/admin/users/statistics"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.asOf").value("2026-09-28T03:00:00Z"))
            .andExpect(jsonPath("$.loginUserCountLast7Days").value(12))
            .andExpect(jsonPath("$.loginUserCountLast30Days").value(25))
            .andExpect(jsonPath("$.newUserCountLast7Days").value(4))
            .andExpect(jsonPath("$.totalUserCount").value(100));
    }

    @Test
    void loginPeriodAcceptsUtcAndOffsetInstantsAndPreservesFilteredPagination() throws Exception {
        Fixture fixture = fixture(UserRole.ADMIN, principal("admin-sub"));
        Instant from = Instant.parse("2026-09-21T03:00:00Z");
        Instant to = Instant.parse("2026-09-28T03:00:00Z");
        when(fixture.directory.users("kim", 2, 20, from, to))
            .thenReturn(new UserPage(List.of(), 2, 20, 21, 2, true, false));

        fixture.mvc.perform(get("/api/v1/admin/users")
                .queryParam("query", "kim").queryParam("page", "2")
                .queryParam("lastLoginFrom", "2026-09-21T12:00:00+09:00")
                .queryParam("lastLoginTo", "2026-09-28T03:00:00Z"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalItems").value(21))
            .andExpect(jsonPath("$.totalPages").value(2));
        verify(fixture.directory).users("kim", 2, 20, from, to);
    }

    @Test
    void invalidOrTimezoneFreeLoginTimestampsReturnTheAdminErrorContract() throws Exception {
        Fixture fixture = fixture(UserRole.ADMIN, principal("admin-sub"));
        for (String value : List.of("not-a-date", "2026-09-21T03:00:00")) {
            fixture.mvc.perform(get("/api/v1/admin/users").queryParam("lastLoginFrom", value))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("ADMIN_USER_INVALID_REQUEST"))
                .andExpect(jsonPath("$.details.parameter").value("lastLoginFrom"));
        }
        fixture.mvc.perform(get("/api/v1/admin/users").queryParam("lastLoginTo", "not-a-date"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.details.parameter").value("lastLoginTo"));
        verifyNoInteractions(fixture.directory);
    }

    private Fixture fixture(UserRole actorRole, OAuth2User principal) {
        UserAccountService accounts = mock(UserAccountService.class);
        UserAccount actor = mock(UserAccount.class);
        when(accounts.getByGoogleSubOrThrow(any())).thenReturn(actor);
        when(actor.getRole()).thenReturn(actorRole);
        AdminUserDirectoryService directory = mock(AdminUserDirectoryService.class);
        AdminUserDirectoryController controller = new AdminUserDirectoryController(
            new AdminActorResolver(accounts), directory
        );
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new AdminUserDirectoryApiExceptionHandler())
            .setCustomArgumentResolvers(new PrincipalResolver(principal))
            .build();
        return new Fixture(mvc, directory);
    }

    private OAuth2User principal(String sub) {
        OAuth2User principal = mock(OAuth2User.class);
        when(principal.<String>getAttribute("sub")).thenReturn(sub);
        return principal;
    }

    private record Fixture(MockMvc mvc, AdminUserDirectoryService directory) {
    }

    private static final class PrincipalResolver
        implements org.springframework.web.method.support.HandlerMethodArgumentResolver {

        private final OAuth2User principal;

        private PrincipalResolver(OAuth2User principal) {
            this.principal = principal;
        }

        @Override
        public boolean supportsParameter(org.springframework.core.MethodParameter parameter) {
            return parameter.hasParameterAnnotation(AuthenticationPrincipal.class);
        }

        @Override
        public Object resolveArgument(
            org.springframework.core.MethodParameter parameter,
            org.springframework.web.method.support.ModelAndViewContainer container,
            org.springframework.web.context.request.NativeWebRequest request,
            org.springframework.web.bind.support.WebDataBinderFactory binderFactory
        ) {
            return principal;
        }
    }
}
