package wcwdfu.weasel.chat.api.response

@kotlin.jvm.JvmRecord
data class ChatMessageResponse(
    val id: Long?,
    val threadId: Long?,
    val role: String?,
    val userTurnIndex: Int?,
    val content: String?,
    val contentJson: MutableMap<String, Any?>?,
    val attachments: MutableList<ChatAttachmentResponse>?,
    val createdAt: Long
)
