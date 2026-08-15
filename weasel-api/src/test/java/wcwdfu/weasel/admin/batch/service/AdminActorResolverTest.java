package wcwdfu.weasel.admin.batch.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.user.account.domain.UserAccount;
import wcwdfu.weasel.user.account.domain.UserRole;
import wcwdfu.weasel.user.account.service.UserAccountService;

class AdminActorResolverTest {

    private final UserAccountService userAccountService = Mockito.mock(UserAccountService.class);
    private final AdminActorResolver resolver = new AdminActorResolver(userAccountService);

    @Test
    void requiresDatabaseAdminRoleInsteadOfTrustingSessionAuthorities() {
        UserAccount user = user();
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);

        assertThatThrownBy(() -> resolver.requireAdmin(principal("ROLE_ADMIN")))
            .isInstanceOfSatisfying(AdminBatchApiException.class, exception -> {
                assertThat(exception.getStatus().value()).isEqualTo(403);
                assertThat(exception.getCode()).isEqualTo("ADMIN_PERMISSION_REQUIRED");
            });
    }

    @Test
    void acceptsAdminRoleEvenWhenExistingSessionHasOnlyUserAuthority() {
        UserAccount user = user();
        ReflectionTestUtils.setField(user, "role", UserRole.ADMIN);
        when(userAccountService.getByGoogleSubOrThrow("google-sub")).thenReturn(user);

        assertThat(resolver.requireAdmin(principal("ROLE_USER"))).isSameAs(user);
    }

    private OAuth2User principal(String authority) {
        return new DefaultOAuth2User(
            List.of(new SimpleGrantedAuthority(authority)),
            Map.of("sub", "google-sub"),
            "sub"
        );
    }

    private UserAccount user() {
        return new UserAccount(
            "google-sub",
            "admin@example.com",
            true,
            "Admin",
            "Admin",
            null,
            Instant.parse("2026-08-15T00:00:00Z")
        );
    }
}
