package wcwdfu.weasel.payment.api.response

@kotlin.jvm.JvmRecord
data class PortOneWebhookResponse(
    val received: Boolean,
    val duplicate: Boolean,
    val processed: Boolean,
    val eventId: String?,
    val paymentId: String?
)
