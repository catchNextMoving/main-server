package wcwdfu.weasel.community.api.response

@kotlin.jvm.JvmRecord
data class CommunityErrorResponse(
    val code: String?,
    val message: String?,
    val fieldErrors: MutableList<CommunityFieldError>?,
    val traceId: String?
)
