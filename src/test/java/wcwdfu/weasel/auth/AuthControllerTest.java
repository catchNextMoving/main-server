package wcwdfu.weasel.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import wcwdfu.weasel.auth.api.AuthController;
import wcwdfu.weasel.auth.api.response.AuthMeResponse;
import wcwdfu.weasel.auth.service.UserAccountService;
import wcwdfu.weasel.user.domain.UserAccount;

class AuthControllerTest {

    @Test
    void meShouldReturnGooglePrincipalFields() {
        UserAccountService userAccountService = Mockito.mock(UserAccountService.class);
        AuthController authController = new AuthController(userAccountService);

        OAuth2User user = new DefaultOAuth2User(
            List.of(new SimpleGrantedAuthority("ROLE_USER")),
            Map.of(
                "sub", "google-sub-123",
                "email", "user@example.com",
                "name", "User",
                "picture", "https://example.com/picture.png"
            ),
            "sub"
        );
        when(userAccountService.getByGoogleSubOrThrow("google-sub-123"))
            .thenReturn(new UserAccount(
                "google-sub-123",
                "user@example.com",
                true,
                "User",
                "User",
                "https://example.com/picture.png",
                java.time.Instant.parse("2026-05-08T00:00:00Z")
            ));

        AuthMeResponse result = authController.me(user);

        assertThat(result.provider()).isEqualTo("google");
        assertThat(result.sub()).isEqualTo("google-sub-123");
        assertThat(result.email()).isEqualTo("user@example.com");
        assertThat(result.emailVerified()).isTrue();
        assertThat(result.nickname()).isEqualTo("User");
    }
}
