package wcwdfu.weasel.payment.api

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.client.RestClientException
import org.springframework.web.server.ResponseStatusException
import wcwdfu.weasel.payment.domain.PaymentPhoneRequiredException

@RestControllerAdvice(
    assignableTypes = [PaymentController::class, SubscriptionController::class, PortOneWebhookController::class
    ]
)
class PaymentApiExceptionHandler {
    @ExceptionHandler(PaymentPhoneRequiredException::class)
    fun handlePaymentPhoneRequired(
        exception: PaymentPhoneRequiredException
    ): ResponseEntity<PaymentErrorResponse> {
        return ResponseEntity
            .status(HttpStatus.CONFLICT)
            .body<PaymentErrorResponse>(
                PaymentErrorResponse.Companion.of(
                    "PAYMENT_PHONE_REQUIRED",
                    exception.message,
                    java.util.Map.of<String, Any?>("parameter", "phoneNumber")
                )
            )
    }

    @ExceptionHandler(IllegalArgumentException::class)
    fun handleIllegalArgument(exception: IllegalArgumentException): ResponseEntity<PaymentErrorResponse> {
        log.warn("Payment request rejected: {}", exception.message)
        return ResponseEntity
            .badRequest()
            .body<PaymentErrorResponse>(
                PaymentErrorResponse.Companion.of(
                    "INVALID_PAYMENT_REQUEST",
                    exception.message
                )
            )
    }

    @ExceptionHandler(IllegalStateException::class)
    fun handleIllegalState(exception: IllegalStateException): ResponseEntity<PaymentErrorResponse> {
        log.warn("Payment state conflict: {}", exception.message)
        return ResponseEntity
            .status(HttpStatus.CONFLICT)
            .body<PaymentErrorResponse>(PaymentErrorResponse.Companion.of("PAYMENT_STATE_CONFLICT", exception.message))
    }

    @ExceptionHandler(ResponseStatusException::class)
    fun handleResponseStatus(exception: ResponseStatusException): ResponseEntity<PaymentErrorResponse> {
        var status = HttpStatus.resolve(exception.getStatusCode().value())
        if (status == null) status = HttpStatus.BAD_REQUEST
        log.warn(
            "Payment request rejected with status {}: {}",
            exception.getStatusCode().value(),
            exception.getReason()
        )
        return ResponseEntity
            .status(status)
            .body<PaymentErrorResponse>(
                PaymentErrorResponse.Companion.of(
                    "PAYMENT_REQUEST_REJECTED",
                    if (exception.getReason() == null) "Payment request rejected." else exception.getReason(),
                    java.util.Map.of<String, Any?>("status", exception.getStatusCode().value())
                )
            )
    }

    @ExceptionHandler(RestClientException::class)
    fun handleRestClient(exception: RestClientException): ResponseEntity<PaymentErrorResponse> {
        log.warn("PortOne request failed: {}", exception.javaClass.getSimpleName())
        return ResponseEntity
            .status(HttpStatus.BAD_GATEWAY)
            .body<PaymentErrorResponse>(
                PaymentErrorResponse.Companion.of(
                    "PORTONE_API_ERROR",
                    "PortOne request failed.",
                    java.util.Map.of<String, Any?>("exception", exception.javaClass.getSimpleName())
                )
            )
    }

    companion object { private val log: Logger = LoggerFactory.getLogger(PaymentApiExceptionHandler::class.java) }
}
