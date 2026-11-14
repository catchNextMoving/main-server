package wcwdfu.weasel.auth

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.http.HttpStatus
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.oauth2.core.user.DefaultOAuth2User
import org.springframework.security.oauth2.core.user.OAuth2User
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import wcwdfu.weasel.auth.api.AuthController
import wcwdfu.weasel.auth.api.request.UpdateMyProfileRequest
import wcwdfu.weasel.auth.api.response.AuthMeResponse
import wcwdfu.weasel.auth.service.AuthMeService
import wcwdfu.weasel.user.account.domain.AccountTier

class AuthControllerTest {
    @Test
    fun meShouldReturnCurrentUserProfile() {
        val authMeService: AuthMeService = Mockito.mock<AuthMeService>(AuthMeService::class.java)
        val authController = AuthController(authMeService)

        val user: OAuth2User = DefaultOAuth2User(
            java.util.List.of<SimpleGrantedAuthority>(SimpleGrantedAuthority("ROLE_USER")),
            java.util.Map.of<String, Any?>(
                "sub", "google-sub-123",
                "email", "user@example.com",
                "name", "User",
                "picture", "https://example.com/picture.png"
            ),
            "sub"
        )
        org.mockito.kotlin.whenever(authMeService.getMe("google-sub-123"))
            .thenReturn(
                AuthMeResponse(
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
                )
            )

        val response = authController.me(user)
        Assertions.assertThat(response.statusCode).isEqualTo(HttpStatus.OK)
        val result = response.body

        Assertions.assertThat(result!!.provider).isEqualTo("google")
        Assertions.assertThat(result.sub).isEqualTo("google-sub-123")
        Assertions.assertThat(result.userId).isEqualTo(1L)
        Assertions.assertThat(result.email).isEqualTo("user@example.com")
        Assertions.assertThat(result.emailVerified).isTrue()
        Assertions.assertThat(result.nickname).isEqualTo("User")
        Assertions.assertThat(result.tokenBalance).isEqualTo(7L)
        Assertions.assertThat(result.identityVerified).isTrue()
        Assertions.assertThat<AccountTier?>(result.accountTier).isEqualTo(AccountTier.FREE)
        val json = JsonMapper.builder().build().valueToTree<JsonNode?>(result)
        Assertions.assertThat(json.path("accountTier").asText()).isEqualTo("FREE")
        Assertions.assertThat(json.path("role").asText()).isEqualTo("user")
    }

    @Test
    fun meShouldReturnUnauthorizedWhenPrincipalIsMissing() {
        val authMeService = Mockito.mock(AuthMeService::class.java)
        val response = AuthController(authMeService).me(null)

        Assertions.assertThat(response.statusCode).isEqualTo(HttpStatus.UNAUTHORIZED)
        Assertions.assertThat(response.body).isNull()
        Mockito.verifyNoInteractions(authMeService)
    }

    @Test
    fun updateMeShouldPassCurrentGoogleSubjectAndProfileFields() {
        val authMeService: AuthMeService = Mockito.mock<AuthMeService>(AuthMeService::class.java)
        val authController = AuthController(authMeService)
        val user: OAuth2User = DefaultOAuth2User(
            java.util.List.of<SimpleGrantedAuthority>(SimpleGrantedAuthority("ROLE_USER")),
            java.util.Map.of<String, Any?>("sub", "google-sub-123"),
            "sub"
        )
        val request = UpdateMyProfileRequest("nickname", "010-1234-5678")
        val expected: AuthMeResponse? = Mockito.mock<AuthMeResponse>(AuthMeResponse::class.java)
        org.mockito.kotlin.whenever(authMeService.updateMe("google-sub-123", request)).thenReturn(expected)

        val result = authController.updateMe(user, request)

        Assertions.assertThat<AuthMeResponse?>(result).isSameAs(expected)
        Mockito.verify<AuthMeService>(authMeService).updateMe("google-sub-123", request)
    }
}
