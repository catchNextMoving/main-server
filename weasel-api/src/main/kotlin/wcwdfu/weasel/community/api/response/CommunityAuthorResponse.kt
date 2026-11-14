package wcwdfu.weasel.community.api.response

import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.domain.UserStatus

@kotlin.jvm.JvmRecord
data class CommunityAuthorResponse(val id: String?, val name: String?, val role: String?) {
    companion object {
        fun from(user: UserAccount): CommunityAuthorResponse {
            return CommunityAuthorResponse(
                user.id.toString(),
                if (user.status == UserStatus.DELETED) "탈퇴한 사용자" else user.getNickname(),
                if (user.role == UserRole.ADMIN) "admin" else "member"
            )
        }
    }
}
