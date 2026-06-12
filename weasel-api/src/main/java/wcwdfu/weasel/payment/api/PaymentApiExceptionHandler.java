package wcwdfu.weasel.payment.api;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientException;
import org.springframework.web.server.ResponseStatusException;

@RestControllerAdvice(assignableTypes = {
    PaymentController.class,
    SubscriptionController.class,
    PortOneWebhookController.class
})
public class PaymentApiExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<PaymentErrorResponse> handleIllegalArgument(IllegalArgumentException exception) {
        return ResponseEntity
            .badRequest()
            .body(PaymentErrorResponse.of("INVALID_PAYMENT_REQUEST", exception.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<PaymentErrorResponse> handleIllegalState(IllegalStateException exception) {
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
        return ResponseEntity
            .status(HttpStatus.BAD_GATEWAY)
            .body(PaymentErrorResponse.of(
                "PORTONE_API_ERROR",
                "PortOne request failed.",
                Map.of("exception", exception.getClass().getSimpleName())
            ));
    }
}
