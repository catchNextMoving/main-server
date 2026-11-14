package wcwdfu.weasel.payment.api.response

import java.time.Instant

@kotlin.jvm.JvmRecord
data class CancelSubscriptionResponse(
    val canceled: Boolean,
    val planCode: String?,
    val currentPeriodEnd: Instant?
)
