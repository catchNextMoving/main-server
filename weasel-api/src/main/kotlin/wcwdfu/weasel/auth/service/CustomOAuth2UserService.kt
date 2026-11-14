package wcwdfu.weasel.auth.service

import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService
import org.springframework.security.oauth2.core.OAuth2AuthenticationException
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.stereotype.Service
import wcwdfu.weasel.user.account.service.UserAccountService

@Service
class CustomOAuth2UserService(private val userAccountService: UserAccountService) :
    OAuth2UserService<OAuth2UserRequest, OAuth2User> {
    private val delegate = DefaultOAuth2UserService()

    @kotlin.Throws(OAuth2AuthenticationException::class)
    override fun loadUser(userRequest: OAuth2UserRequest): OAuth2User {
        val oauth2User = delegate.loadUser(userRequest)
        val profile: GoogleUserProfile = GoogleUserProfile.Companion.fromOAuth2User(oauth2User)

        userAccountService.upsertGoogleUser(
            profile.googleSub,
            profile.email,
            profile.emailVerified,
            profile.name,
            profile.pictureUrl
        )
        return oauth2User
    }
}
