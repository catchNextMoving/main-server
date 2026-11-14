package wcwdfu.weasel.admin.user.api

import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.Error

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import wcwdfu.weasel.admin.batch.service.AdminBatchApiException
import wcwdfu.weasel.admin.user.service.AdminUserDirectoryApiException

@RestControllerAdvice(assignableTypes = [AdminUserDirectoryController::class])
class AdminUserDirectoryApiExceptionHandler {
    @ExceptionHandler(AdminUserDirectoryApiException::class)
    fun handleDirectoryException(exception: AdminUserDirectoryApiException): ResponseEntity<AdminUserDirectoryResponses.Error> {
        return ResponseEntity.status(exception.status).body<AdminUserDirectoryResponses.Error>(
            AdminUserDirectoryResponses.Error(
                exception.code, exception.message, exception.details
            )
        )
    }

    @ExceptionHandler(AdminBatchApiException::class)
    fun handleAdminException(exception: AdminBatchApiException): ResponseEntity<AdminUserDirectoryResponses.Error> {
        return ResponseEntity.status(exception.status).body<AdminUserDirectoryResponses.Error>(
            AdminUserDirectoryResponses.Error(
                exception.code, exception.message, exception.details
            )
        )
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    fun handleTypeMismatch(exception: MethodArgumentTypeMismatchException): ResponseEntity<AdminUserDirectoryResponses.Error> {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body<AdminUserDirectoryResponses.Error>(
            AdminUserDirectoryResponses.Error(
                "ADMIN_USER_INVALID_REQUEST",
                "요청 파라미터 형식을 확인해 주세요.",
                java.util.Map.of<String, Any?>("parameter", exception.getName())
            )
        )
    }
}
