package wcwdfu.weasel.payment.api

import java.time.Instant

@kotlin.jvm.JvmRecord
data class PaymentErrorResponse(
    val code: String?,
    val message: String?,
    val details: MutableMap<String, Any?>?,
    val timestamp: Instant?
) {
    companion object {
        fun of(code: String?, message: String?): PaymentErrorResponse {
            return PaymentErrorResponse(code, message, java.util.Map.of<String, Any?>(), Instant.now())
        }

        fun of(code: String?, message: String?, details: MutableMap<String, Any?>?): PaymentErrorResponse {
            return PaymentErrorResponse(
                code,
                message,
                if (details == null) java.util.Map.of<String, Any?>() else details,
                Instant.now()
            )
        }
    }
}
