package wcwdfu.weasel.auth.service

import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.oidc.user.OidcUser
import org.springframework.stereotype.Service
import wcwdfu.weasel.user.account.service.UserAccountService

@Service
class CustomOidcUserService(private val userAccountService: UserAccountService) :
    OAuth2UserService<OidcUserRequest, OidcUser> {
    private val delegate = OidcUserService()

    @kotlin.Throws(OAuth2AuthenticationException::class)
    override fun loadUser(userRequest: OidcUserRequest): OidcUser {
        val oidcUser = delegate.loadUser(userRequest)
        val profile: GoogleUserProfile = GoogleUserProfile.Companion.fromOidcUser(oidcUser)

        userAccountService.upsertGoogleUser(
            profile.googleSub,
            profile.email,
            profile.emailVerified,
            profile.name,
            profile.pictureUrl
        )

        return oidcUser
    }
}
