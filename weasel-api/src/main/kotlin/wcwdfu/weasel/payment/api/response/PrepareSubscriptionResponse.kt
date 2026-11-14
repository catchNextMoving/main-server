package wcwdfu.weasel.payment.api.response

@kotlin.jvm.JvmRecord
data class PrepareSubscriptionResponse(
    val storeId: String?,
    val channelKey: String?,
    val billingKeyMethod: String?,
    val issueId: String?,
    val issueName: String?,
    val planCode: String?,
    val planName: String?,
    val amount: Long,
    val currency: String?,
    val billingPeriodDays: Int,
    val customer: PaymentCustomerResponse?
)
