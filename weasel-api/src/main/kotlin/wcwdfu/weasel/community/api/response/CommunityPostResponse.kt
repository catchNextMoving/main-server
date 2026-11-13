package wcwdfu.weasel.community.api.response

import tools.jackson.databind.JsonNode
import java.time.Instant

@kotlin.jvm.JvmRecord
data class CommunityPostResponse(
    val id: String?,
    val category: String?,
    val author: CommunityAuthorResponse?,
    val title: String?,
    val contentDocument: JsonNode?,
    val contentText: String?,
    val contentSchemaVersion: Int?,
    val noticeContents: MutableMap<String, CommunityNoticeContentResponse>?,
    val createdAt: Instant?,
    val updatedAt: Instant?,
    val viewCount: Long,
    val commentCount: Long,
    val likeCount: Long,
    val dislikeCount: Long,
    val myReaction: String?,
    val isBookmarked: Boolean,
    val isAuthor: Boolean,
    val isPinned: Boolean,
    val imageAttachments: MutableList<CommunityImageAttachmentResponse>?
)
