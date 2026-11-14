package wcwdfu.weasel.payment.api.response

import java.time.Instant

@kotlin.jvm.JvmRecord
data class StartSubscriptionResponse(
    val paid: Boolean,
    val subscriptionActivated: Boolean,
    val paymentId: String?,
    val planCode: String?,
    val billingAnchorDay: Int?,
    val periodTokenAmount: Long,
    val periodTokenRemaining: Long,
    val currentPeriodStart: Instant?,
    val currentPeriodEnd: Instant?,
    val nextPaymentId: String?,
    val nextPaymentScheduledAt: Instant?
)
