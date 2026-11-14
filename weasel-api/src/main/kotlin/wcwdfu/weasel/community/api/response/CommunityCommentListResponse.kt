package wcwdfu.weasel.community.api.response

@kotlin.jvm.JvmRecord
data class CommunityCommentListResponse(
    val items: MutableList<CommunityCommentResponse>?,
    val page: Int,
    val pageSize: Int,
    val totalItems: Long,
    val totalPages: Int
)
