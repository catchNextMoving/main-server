package wcwdfu.weasel.payment.api.request

@kotlin.jvm.JvmRecord
data class StartSubscriptionRequest(
    val planCode: String?,
    val billingKey: String?
)
