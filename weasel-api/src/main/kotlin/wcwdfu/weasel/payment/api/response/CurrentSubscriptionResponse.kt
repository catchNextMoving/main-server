package wcwdfu.weasel.payment.api.response

import java.time.Instant

@kotlin.jvm.JvmRecord
data class CurrentSubscriptionResponse(
    val subscribed: Boolean,
    val accessActive: Boolean,
    val status: String?,
    val planCode: String?,
    val planName: String?,
    val scheduledPlanCode: String?,
    val scheduledPlanName: String?,
    val amount: Long,
    val currency: String?,
    val billingPeriodDays: Int?,
    val billingAnchorDay: Int?,
    val periodTokenAmount: Long,
    val periodTokenRemaining: Long,
    val weeklyQuestionLimit: Int?,
    val currentPeriodStart: Instant?,
    val currentPeriodEnd: Instant?,
    val canceledAt: Instant?,
    val nextPaymentId: String?,
    val nextPaymentScheduledAt: Instant?
) {
    companion object {
        fun none(): CurrentSubscriptionResponse {
            return CurrentSubscriptionResponse(
                false,
                false,
                "NONE",
                null,
                null,
                null,
                null,
                0L,
                null,
                null,
                null,
                0L,
                0L,
                null,
                null,
                null,
                null,
                null,
                null
            )
        }
    }
}
