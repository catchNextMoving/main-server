package wcwdfu.weasel.community.service

import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.user.account.domain.UserAccount

@Component
class CommunityAuthorizationPolicy {
    fun requireCanCreatePost(actor: CommunityActor, category: CommunityCategory?) {
        if (category == CommunityCategory.NOTICES && !actor.isAdmin) forbidden("운영자의 글은 관리자만 작성할 수 있습니다.")
    }

    fun requireCanManage(actor: CommunityActor, author: UserAccount) {
        if (!actor.isAdmin && actor.userId() != author.id) forbidden("본인이 작성한 항목만 수정하거나 삭제할 수 있습니다.")
    }

    fun requireAdmin(actor: CommunityActor) { if (!actor.isAdmin) forbidden("관리자 권한이 필요합니다.") }

    fun requireCanPin(actor: CommunityActor, category: CommunityCategory?) {
        requireAdmin(actor)
        if (category != CommunityCategory.NOTICES) {
            throw CommunityApiException(
                HttpStatus.CONFLICT,
                "COMMUNITY_PIN_NOT_ALLOWED",
                "운영자의 글만 고정할 수 있습니다."
            )
        }
    }

    private fun forbidden(message: String?) {
        throw CommunityApiException(HttpStatus.FORBIDDEN, "COMMUNITY_FORBIDDEN", message)
    }
}
