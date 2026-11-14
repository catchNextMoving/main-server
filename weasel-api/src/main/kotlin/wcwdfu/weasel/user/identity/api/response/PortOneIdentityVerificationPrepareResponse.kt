package wcwdfu.weasel.user.identity.api.response

@kotlin.jvm.JvmRecord
data class PortOneIdentityVerificationPrepareResponse(
    val storeId: String?,
    val channelKey: String?,
    val identityVerificationId: String?
)
