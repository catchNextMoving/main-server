package wcwdfu.weasel.payment.api.request

@kotlin.jvm.JvmRecord
data class ConfirmOneTimePaymentRequest(
    val paymentId: String?
)
