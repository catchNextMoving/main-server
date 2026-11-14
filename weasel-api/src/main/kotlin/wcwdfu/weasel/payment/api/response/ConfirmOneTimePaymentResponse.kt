package wcwdfu.weasel.payment.api.response

import java.time.Instant

@kotlin.jvm.JvmRecord
data class ConfirmOneTimePaymentResponse(
    val paid: Boolean,
    val tokenGranted: Boolean,
    val paymentId: String?,
    val tokenBalance: Long,
    val grantedTokenAmount: Long,
    val tokenExpiresAt: Instant?
)
