package wcwdfu.weasel.payment.api.response

@kotlin.jvm.JvmRecord
data class PrepareOneTimePaymentResponse(
    val storeId: String?,
    val channelKey: String?,
    val paymentId: String?,
    val orderName: String?,
    val amount: Long,
    val currency: String?,
    val productCode: String?,
    val tokenAmount: Long,
    val tokenExpiresInDays: Int,
    val customer: PaymentCustomerResponse?
)
