package wcwdfu.weasel.community.service

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.http.HttpStatus
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.stereotype.Component
import wcwdfu.weasel.user.account.service.UserAccountService

@Component
class CommunityActorResolver(private val userAccountService: UserAccountService) {
    fun optional(principal: OAuth2User?): CommunityActor? {
        if (principal == null) return null
        val sub = principal.getAttribute<String>("sub")
        if (sub == null || sub.isJavaBlank()) return null
        return CommunityActor(userAccountService.getByGoogleSubOrThrow(sub))
    }

    fun require(principal: OAuth2User?): CommunityActor {
        val actor = optional(principal)
        if (actor == null) {
            throw CommunityApiException(
                HttpStatus.UNAUTHORIZED,
                "COMMUNITY_AUTHENTICATION_REQUIRED",
                "로그인이 필요합니다."
            )
        }
        return actor
    }
}
