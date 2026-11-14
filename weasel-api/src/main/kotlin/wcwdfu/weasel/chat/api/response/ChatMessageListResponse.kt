package wcwdfu.weasel.chat.api.response

@kotlin.jvm.JvmRecord
data class ChatMessageListResponse(
    val threadId: Long?,
    val messages: MutableList<ChatMessageResponse>?,
    val nextBeforeMessageId: Long?
)
