package wcwdfu.weasel.chat.api.response

@kotlin.jvm.JvmRecord
data class ChatThreadListResponse(
    val threads: MutableList<ChatThreadResponse>?,
    val nextBeforeLastMessageAt: Long?,
    val nextBeforeThreadId: Long?
)
