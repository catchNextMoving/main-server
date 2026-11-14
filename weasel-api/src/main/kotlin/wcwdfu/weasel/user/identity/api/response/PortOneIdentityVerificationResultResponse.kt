package wcwdfu.weasel.user.identity.api.response

@kotlin.jvm.JvmRecord
data class PortOneIdentityVerificationResultResponse(
    val verified: Boolean,
    val trialGranted: Boolean,
    val duplicateIdentity: Boolean,
    val tokenBalance: Long
)
