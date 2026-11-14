package wcwdfu.weasel.community.api.response

import java.time.Instant

@kotlin.jvm.JvmRecord
data class CommunityPostSummaryResponse(
    val id: String?,
    val category: String?,
    val author: CommunityAuthorResponse?,
    val title: String?,
    val contentText: String?,
    val noticeContents: MutableMap<String, CommunityNoticeSummaryResponse>?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
    val viewCount: Long,
    val commentCount: Long,
    val imageAttachmentCount: Long,
    val likeCount: Long,
    val dislikeCount: Long,
    val myReaction: String?,
    val isBookmarked: Boolean,
    val isAuthor: Boolean,
    val isPinned: Boolean,
    val isDeleted: Boolean
)
