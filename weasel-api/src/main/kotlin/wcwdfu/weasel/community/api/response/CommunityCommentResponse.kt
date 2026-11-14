package wcwdfu.weasel.community.api.response

import java.time.Instant

@kotlin.jvm.JvmRecord
data class CommunityCommentResponse(
    val id: String?,
    val postId: String?,
    val postCategory: String?,
    val parentCommentId: String?,
    val depth: Int,
    val author: CommunityAuthorResponse?,
    val content: String?,
    val createdAt: Instant?,
    val editedAt: Instant?,
    val likeCount: Long,
    val dislikeCount: Long,
    val myReaction: String?,
    val isAuthor: Boolean,
    val isDeleted: Boolean,
    val isPostDeleted: Boolean
)
