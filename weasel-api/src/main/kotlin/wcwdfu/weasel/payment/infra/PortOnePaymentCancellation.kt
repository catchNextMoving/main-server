package wcwdfu.weasel.payment.infra

import com.fasterxml.jackson.annotation.JsonProperty
import java.time.Instant

@kotlin.jvm.JvmRecord
data class PortOnePaymentCancellation(
    val cancellationId: String?,
    val status: String?,
    val cancelledAt: Instant?,
    val failureReason: String?
) {
    @get:JsonProperty("succeeded")
    val isSucceeded: Boolean
        get() = "SUCCEEDED" == status

    @get:JsonProperty("requested")
    val isRequested: Boolean
        get() = "REQUESTED" == status
}
