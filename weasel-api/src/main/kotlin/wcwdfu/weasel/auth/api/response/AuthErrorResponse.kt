package wcwdfu.weasel.auth.api.response

@kotlin.jvm.JvmRecord
data class AuthErrorResponse(
    val code: String?,
    val message: String?,
    val details: MutableMap<String, Any?>?
)
