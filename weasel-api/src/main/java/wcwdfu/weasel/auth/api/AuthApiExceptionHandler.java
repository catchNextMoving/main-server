package wcwdfu.weasel.auth.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import wcwdfu.weasel.auth.api.response.AuthErrorResponse;
import wcwdfu.weasel.auth.service.AuthApiException;

@RestControllerAdvice(assignableTypes = AuthController.class)
public class AuthApiExceptionHandler {

    @ExceptionHandler(AuthApiException.class)
    public ResponseEntity<AuthErrorResponse> handleAuthApiException(AuthApiException exception) {
        return ResponseEntity.status(exception.getStatus()).body(new AuthErrorResponse(
            exception.getCode(),
            exception.getMessage(),
            exception.getDetails()
        ));
    }
}
