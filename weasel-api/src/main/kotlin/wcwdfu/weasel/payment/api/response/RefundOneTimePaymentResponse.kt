package wcwdfu.weasel.payment.api.response

@kotlin.jvm.JvmRecord
data class RefundOneTimePaymentResponse(
    val refundRequested: Boolean,
    val refundSucceeded: Boolean,
    val refundStatus: String?,
    val paymentId: String?,
    val cancellationId: String?,
    val refundedAmount: Long,
    val currency: String?,
    val tokenBalance: Long,
    val failureReason: String?
)
