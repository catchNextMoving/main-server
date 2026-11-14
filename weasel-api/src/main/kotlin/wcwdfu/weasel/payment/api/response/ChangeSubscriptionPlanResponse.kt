package wcwdfu.weasel.payment.api.response

import java.time.Instant

@kotlin.jvm.JvmRecord
data class ChangeSubscriptionPlanResponse(
    val changeType: String?,
    val changedImmediately: Boolean,
    val scheduledForNextPeriod: Boolean,
    val currentPlanCode: String?,
    val scheduledPlanCode: String?,
    val paymentId: String?,
    val chargedAmount: Long,
    val currency: String?,
    val additionalTokenAmount: Long,
    val periodTokenAmount: Long,
    val periodTokenRemaining: Long,
    val currentPeriodEnd: Instant?,
    val nextPaymentId: String?,
    val nextPaymentScheduledAt: Instant?
)
