package wcwdfu.weasel.auth.api

import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import wcwdfu.weasel.auth.api.response.AuthErrorResponse
import wcwdfu.weasel.auth.service.AuthApiException

@RestControllerAdvice(assignableTypes = [AuthController::class])
class AuthApiExceptionHandler {
    @ExceptionHandler(AuthApiException::class)
    fun handleAuthApiException(exception: AuthApiException): ResponseEntity<AuthErrorResponse> {
        return ResponseEntity.status(exception.status).body<AuthErrorResponse>(
            AuthErrorResponse(
                exception.code,
                exception.message,
                exception.details
            )
        )
    }
}
