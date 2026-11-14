package wcwdfu.weasel.search.api.response

@kotlin.jvm.JvmRecord
data class ChartSearchStreamEvent(
    val requestId: Long?,
    val threadId: Long?,
    val userMessageId: Long?,
    val assistantMessageId: Long?,
    val status: String?,
    val stage: String?,
    val assistantContentJson: MutableMap<String, Any?>?,
    val completedAt: Long?
)
