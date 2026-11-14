package wcwdfu.weasel.search.api.response

@kotlin.jvm.JvmRecord
data class ChartSearchStatusResponse(
    val requestId: Long?,
    val threadId: Long?,
    val userMessageId: Long?,
    val assistantMessageId: Long?,
    val status: String?,
    val stage: String?,
    val searchMode: String?,
    val assistantContentJson: MutableMap<String, Any?>?,
    val errorCode: String?,
    val errorMessage: String?,
    val createdAt: Long,
    val completedAt: Long?
)
