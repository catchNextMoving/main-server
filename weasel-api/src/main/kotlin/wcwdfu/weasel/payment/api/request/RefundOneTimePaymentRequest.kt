package wcwdfu.weasel.payment.api.request

@kotlin.jvm.JvmRecord
data class RefundOneTimePaymentRequest(
    val paymentId: String?,
    val reason: String?
)
