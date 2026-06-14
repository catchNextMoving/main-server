package wcwdfu.weasel.user.identity.api;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientException;

@RestControllerAdvice(assignableTypes = IdentityVerificationController.class)
public class IdentityVerificationApiExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<IdentityVerificationErrorResponse> handleIllegalArgument(
        IllegalArgumentException exception
    ) {
        return ResponseEntity
            .badRequest()
            .body(IdentityVerificationErrorResponse.of("IDENTITY_INVALID_REQUEST", exception.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<IdentityVerificationErrorResponse> handleIllegalState(
        IllegalStateException exception
    ) {
        return ResponseEntity
            .status(HttpStatus.CONFLICT)
            .body(IdentityVerificationErrorResponse.of("IDENTITY_STATE_CONFLICT", exception.getMessage()));
    }

    @ExceptionHandler(RestClientException.class)
    public ResponseEntity<IdentityVerificationErrorResponse> handleRestClient(RestClientException exception) {
        return ResponseEntity
            .status(HttpStatus.BAD_GATEWAY)
            .body(IdentityVerificationErrorResponse.of(
                "PORTONE_IDENTITY_API_ERROR",
                "PortOne identity verification request failed.",
                Map.of("exception", exception.getClass().getSimpleName())
            ));
    }
}
