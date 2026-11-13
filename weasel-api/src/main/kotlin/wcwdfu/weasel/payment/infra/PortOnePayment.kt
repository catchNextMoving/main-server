package wcwdfu.weasel.payment.infra

import com.fasterxml.jackson.annotation.JsonProperty
import java.time.Instant

@kotlin.jvm.JvmRecord
data class PortOnePayment(
    val paymentId: String?,
    val status: String?,
    val amount: Long,
    val currency: String?,
    val paidAt: Instant?,
    val cancellationId: String?,
    val cancelledAt: Instant?
) {
    @get:JsonProperty("paid")
    val isPaid: Boolean
        get() = "PAID" == status

    @get:JsonProperty("cancelled")
    val isCancelled: Boolean
        get() = "CANCELLED" == status
                || "CANCELED" == status
                || "REFUNDED" == status
                || cancellationId != null
}
