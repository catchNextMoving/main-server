package wcwdfu.weasel.user.identity.api

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.client.RestClientException

@RestControllerAdvice(assignableTypes = [IdentityVerificationController::class])
class IdentityVerificationApiExceptionHandler {
    @ExceptionHandler(IllegalArgumentException::class)
    fun handleIllegalArgument(
        exception: IllegalArgumentException
    ): ResponseEntity<IdentityVerificationErrorResponse> {
        return ResponseEntity
            .badRequest()
            .body<IdentityVerificationErrorResponse>(
                IdentityVerificationErrorResponse.Companion.of(
                    "IDENTITY_INVALID_REQUEST",
                    exception.message
                )
            )
    }

    @ExceptionHandler(IllegalStateException::class)
    fun handleIllegalState(
        exception: IllegalStateException
    ): ResponseEntity<IdentityVerificationErrorResponse> {
        return ResponseEntity
            .status(HttpStatus.CONFLICT)
            .body<IdentityVerificationErrorResponse>(
                IdentityVerificationErrorResponse.Companion.of(
                    "IDENTITY_STATE_CONFLICT",
                    exception.message
                )
            )
    }

    @ExceptionHandler(RestClientException::class)
    fun handleRestClient(exception: RestClientException): ResponseEntity<IdentityVerificationErrorResponse> {
        return ResponseEntity
            .status(HttpStatus.BAD_GATEWAY)
            .body<IdentityVerificationErrorResponse>(
                IdentityVerificationErrorResponse.Companion.of(
                    "PORTONE_IDENTITY_API_ERROR",
                    "PortOne identity verification request failed.",
                    java.util.Map.of<String, Any?>("exception", exception.javaClass.getSimpleName())
                )
            )
    }
}
