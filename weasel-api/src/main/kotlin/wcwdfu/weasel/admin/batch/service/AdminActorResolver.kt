package wcwdfu.weasel.admin.batch.service

import wcwdfu.weasel.common.text.isJavaBlank

import org.springframework.http.HttpStatus
import org.springframework.security.oauth2.core.user.OAuth2User
import org.springframework.stereotype.Component
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.service.UserAccountService

@Component
class AdminActorResolver(private val userAccountService: UserAccountService) {
    fun requireAdmin(principal: OAuth2User?): UserAccount {
        if (principal == null) {
            throw AdminBatchApiException(
                HttpStatus.UNAUTHORIZED,
                "ADMIN_AUTHENTICATION_REQUIRED",
                "로그인이 필요합니다."
            )
        }
        val googleSub = principal.getAttribute<String>("sub")
        if (googleSub == null || googleSub.isJavaBlank()) {
            throw AdminBatchApiException(
                HttpStatus.UNAUTHORIZED,
                "ADMIN_AUTHENTICATION_REQUIRED",
                "유효한 로그인 정보가 필요합니다."
            )
        }

        val user = userAccountService.getByGoogleSubOrThrow(googleSub)
        if (user.role != UserRole.ADMIN) {
            throw AdminBatchApiException(
                HttpStatus.FORBIDDEN,
                "ADMIN_PERMISSION_REQUIRED",
                "관리자 권한이 필요합니다."
            )
        }
        return user
    }
}
