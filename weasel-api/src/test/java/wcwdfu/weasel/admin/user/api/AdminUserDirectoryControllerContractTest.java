package wcwdfu.weasel.admin.user.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import wcwdfu.weasel.admin.batch.service.AdminActorResolver;
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserPage;
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.UserSummary;
import wcwdfu.weasel.admin.user.service.AdminUserDirectoryService;
import wcwdfu.weasel.tradingjournal.service.TradingJournalPolicyService.JournalTier;
import wcwdfu.weasel.user.account.domain.AccountTier;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.service.UserAccountService;

@Tag("medium")
class AdminUserDirectoryControllerContractTest {

    @Test
    void adminReceivesTheExactUserTierPageContract() throws Exception {
        Fixture fixture = fixture(UserRole.ADMIN, principal("admin-sub"));
        when(fixture.directory.users("kim", 2, 20)).thenReturn(new UserPage(
            List.of(new UserSummary(
                7L, "user@example.com", "nickname", "Kim", UserRole.USER,
                AccountTier.PAID, JournalTier.FREE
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
    }

    @Test
    void missingPrincipalReceivesUnauthorized() throws Exception {
        Fixture fixture = fixture(UserRole.ADMIN, null);

        fixture.mvc.perform(get("/api/v1/admin/users"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value("ADMIN_AUTHENTICATION_REQUIRED"));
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
