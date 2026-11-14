package wcwdfu.weasel.community.infra

import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.user.account.domain.UserRole
import wcwdfu.weasel.user.account.domain.UserStatus

import java.time.Instant

interface CommunityPostSummaryProjection {
    val id: Long?
    val category: CommunityCategory?
    val author: AuthorProjection?
    val title: String?
    val contentText: String?
    val pinned: Boolean
    val viewCount: Long
    val commentCount: Long
    val likeCount: Long
    val dislikeCount: Long
    val createdAt: Instant?
    val updatedAt: Instant?
    val deletedAt: Instant?

    interface AuthorProjection {
        val id: Long?
        val nickname: String?
        val status: UserStatus?
        val role: UserRole?
    }
}
