package wcwdfu.weasel.payment.api;

import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;
import wcwdfu.weasel.payment.domain.PaymentPhoneRequiredException;

@RestControllerAdvice(assignableTypes = {
    PaymentController.class,
    SubscriptionController.class,
    PortOneWebhookController.class
})
public class PaymentApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(PaymentApiExceptionHandler.class);

    @ExceptionHandler(PaymentPhoneRequiredException.class)
    public ResponseEntity<PaymentErrorResponse> handlePaymentPhoneRequired(
        PaymentPhoneRequiredException exception
    ) {
        return ResponseEntity
            .status(HttpStatus.CONFLICT)
            .body(PaymentErrorResponse.of(
                "PAYMENT_PHONE_REQUIRED",
                exception.getMessage(),
                Map.of("parameter", "phoneNumber")
            ));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<PaymentErrorResponse> handleIllegalArgument(IllegalArgumentException exception) {
        log.warn("Payment request rejected: {}", exception.getMessage());
        return ResponseEntity
            .badRequest()
            .body(PaymentErrorResponse.of("INVALID_PAYMENT_REQUEST", exception.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<PaymentErrorResponse> handleIllegalState(IllegalStateException exception) {
        log.warn("Payment state conflict: {}", exception.getMessage());
        return ResponseEntity
            .status(HttpStatus.CONFLICT)
            .body(PaymentErrorResponse.of("PAYMENT_STATE_CONFLICT", exception.getMessage()));
    }

    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<PaymentErrorResponse> handleResponseStatus(ResponseStatusException exception) {
        HttpStatus status = HttpStatus.resolve(exception.getStatusCode().value());
        if (status == null) {
            status = HttpStatus.BAD_REQUEST;
        }
        log.warn(
            "Payment request rejected with status {}: {}",
            exception.getStatusCode().value(),
            exception.getReason()
        );
        return ResponseEntity
            .status(status)
            .body(PaymentErrorResponse.of(
                "PAYMENT_REQUEST_REJECTED",
                exception.getReason() == null ? "Payment request rejected." : exception.getReason(),
                Map.of("status", exception.getStatusCode().value())
            ));
    }

    @ExceptionHandler(RestClientException.class)
    public ResponseEntity<PaymentErrorResponse> handleRestClient(RestClientException exception) {
        log.warn("PortOne request failed: {}", exception.getClass().getSimpleName());
        return ResponseEntity
            .status(HttpStatus.BAD_GATEWAY)
            .body(PaymentErrorResponse.of(
                "PORTONE_API_ERROR",
                "PortOne request failed.",
                Map.of("exception", exception.getClass().getSimpleName())
            ));
    }
}
