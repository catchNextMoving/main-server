package wcwdfu.weasel.auth.api.request

@kotlin.jvm.JvmRecord
data class UpdateMyProfileRequest(
    val nickname: String?,
    val phoneNumber: String?
)
