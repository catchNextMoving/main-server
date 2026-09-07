package wcwdfu.weasel.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import wcwdfu.weasel.auth.api.AuthController;
import wcwdfu.weasel.auth.api.response.AuthMeResponse;
import wcwdfu.weasel.auth.api.request.UpdateMyProfileRequest;
import wcwdfu.weasel.auth.service.AuthMeService;
import wcwdfu.weasel.user.account.domain.AccountTier;

class AuthControllerTest {

    @Test
    void meShouldReturnCurrentUserProfile() {
        AuthMeService authMeService = Mockito.mock(AuthMeService.class);
        AuthController authController = new AuthController(authMeService);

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
        when(authMeService.getMe("google-sub-123"))
            .thenReturn(new AuthMeResponse(
                "google",
                "google-sub-123",
                1L,
                "user@example.com",
                true,
                "User",
                "User",
                "https://example.com/picture.png",
                null,
                null,
                null,
                "user",
                AccountTier.FREE,
                "active",
                7L,
                true
            ));

        ResponseEntity<AuthMeResponse> response = authController.me(user);
        AuthMeResponse result = response.getBody();

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result).isNotNull();
        assertThat(result.provider()).isEqualTo("google");
        assertThat(result.sub()).isEqualTo("google-sub-123");
        assertThat(result.userId()).isEqualTo(1L);
        assertThat(result.email()).isEqualTo("user@example.com");
        assertThat(result.emailVerified()).isTrue();
        assertThat(result.nickname()).isEqualTo("User");
        assertThat(result.tokenBalance()).isEqualTo(7L);
        assertThat(result.identityVerified()).isTrue();
        assertThat(result.accountTier()).isEqualTo(AccountTier.FREE);
        var json = tools.jackson.databind.json.JsonMapper.builder().build().valueToTree(result);
        assertThat(json.path("accountTier").asText()).isEqualTo("FREE");
        assertThat(json.path("role").asText()).isEqualTo("user");
    }

    @Test
    void meShouldReturnUnauthorizedWhenPrincipalIsMissing() {
        AuthMeService authMeService = Mockito.mock(AuthMeService.class);
        AuthController authController = new AuthController(authMeService);

        ResponseEntity<AuthMeResponse> response = authController.me(null);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(response.getBody()).isNull();
    }

    @Test
    void updateMeShouldPassCurrentGoogleSubjectAndProfileFields() {
        AuthMeService authMeService = Mockito.mock(AuthMeService.class);
        AuthController authController = new AuthController(authMeService);
        OAuth2User user = new DefaultOAuth2User(
            List.of(new SimpleGrantedAuthority("ROLE_USER")),
            Map.of("sub", "google-sub-123"),
            "sub"
        );
        UpdateMyProfileRequest request = new UpdateMyProfileRequest("nickname", "010-1234-5678");
        AuthMeResponse expected = Mockito.mock(AuthMeResponse.class);
        when(authMeService.updateMe("google-sub-123", request)).thenReturn(expected);

        AuthMeResponse result = authController.updateMe(user, request);

        assertThat(result).isSameAs(expected);
        verify(authMeService).updateMe("google-sub-123", request);
    }
}
