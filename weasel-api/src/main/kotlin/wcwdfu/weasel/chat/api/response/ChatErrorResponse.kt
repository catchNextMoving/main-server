package wcwdfu.weasel.chat.api.response

@kotlin.jvm.JvmRecord
data class ChatErrorResponse(
    val code: String?,
    val message: String?,
    val details: MutableMap<String, Any?>?
)
