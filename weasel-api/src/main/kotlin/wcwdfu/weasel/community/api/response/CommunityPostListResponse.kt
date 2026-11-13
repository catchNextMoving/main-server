package wcwdfu.weasel.community.api.response

@kotlin.jvm.JvmRecord
data class CommunityPostListResponse(
    val items: MutableList<CommunityPostSummaryResponse>?,
    val page: Int,
    val pageSize: Int,
    val totalItems: Long,
    val totalPages: Int
)
