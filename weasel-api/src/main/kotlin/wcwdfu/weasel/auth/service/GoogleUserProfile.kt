package wcwdfu.weasel.auth.service

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.OAuth2Error
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.security.oauth2.core.user.OAuth2User

@kotlin.jvm.JvmRecord
data class GoogleUserProfile(
    val googleSub: String?,
    val email: String?,
    val emailVerified: Boolean,
    val name: String?,
    val pictureUrl: String?
) {
    companion object {
        fun fromOAuth2User(user: OAuth2User): GoogleUserProfile {
            val googleSub = user.getAttribute<String>("sub")
            val email = user.getAttribute<String>("email")
            val name = user.getAttribute<String>("name")
            val picture = user.getAttribute<String>("picture")
            val emailVerified = user.getAttribute<Boolean>("email_verified")
            return of(
                googleSub,
                email,
                emailVerified,
                name,
                picture,
                "invalid_user_info",
                "Missing required Google user attributes"
            )
        }

        fun fromOidcUser(user: OidcUser): GoogleUserProfile {
            return of(
                user.getSubject(),
                user.getEmail(),
                user.getEmailVerified(),
                user.getFullName(),
                user.getPicture(),
                "invalid_oidc_user_info",
                "Missing required Google OIDC user attributes"
            )
        }

        private fun of(
            googleSub: String?,
            email: String?,
            emailVerified: Boolean?,
            name: String?,
            pictureUrl: String?,
            errorCode: String?,
            errorMessage: String?
        ): GoogleUserProfile {
            if (isBlank(googleSub) || isBlank(email) || isBlank(name)) {
                throw OAuth2AuthenticationException(OAuth2Error(errorCode!!), errorMessage)
            }
            return GoogleUserProfile(
                googleSub,
                email,
                true == emailVerified,
                name,
                pictureUrl
            )
        }

        private fun isBlank(value: String?): Boolean { return value == null || value.isJavaBlank() }
    }
}
