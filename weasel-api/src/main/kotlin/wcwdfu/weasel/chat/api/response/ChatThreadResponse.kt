package wcwdfu.weasel.chat.api.response

@kotlin.jvm.JvmRecord
data class ChatThreadResponse(
    val id: Long?,
    val title: String?,
    val status: String?,
    val messageCount: Long,
    val lastMessagePreview: String?,
    val lastMessageAt: Long,
    val createdAt: Long,
    val updatedAt: Long
)
