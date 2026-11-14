package wcwdfu.weasel.payment.infra

import java.time.Instant

@kotlin.jvm.JvmRecord
data class PortOneScheduledPayment(
    val paymentId: String?,
    val timeToPay: Instant?
)
