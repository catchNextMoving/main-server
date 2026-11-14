package wcwdfu.weasel.community.api.response

@kotlin.jvm.JvmRecord
data class CommunityImageAttachmentResponse(
    val id: String?,
    val fileName: String?,
    val url: String?,
    val contentType: String?,
    val size: Long,
    val sortOrder: Int
)
