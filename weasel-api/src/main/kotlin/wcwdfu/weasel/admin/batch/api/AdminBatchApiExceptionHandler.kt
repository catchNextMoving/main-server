package wcwdfu.weasel.admin.batch.api

import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.Error

import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses
import wcwdfu.weasel.admin.batch.service.AdminBatchApiException

@RestControllerAdvice(assignableTypes = [AdminBatchController::class])
class AdminBatchApiExceptionHandler {
    @ExceptionHandler(AdminBatchApiException::class)
    fun handleAdminBatchApiException(exception: AdminBatchApiException): ResponseEntity<AdminBatchResponses.Error> {
        return ResponseEntity.status(exception.status).body<AdminBatchResponses.Error>(
            AdminBatchResponses.Error(
                exception.code,
                exception.message,
                exception.details
            )
        )
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException::class)
    fun handleTypeMismatch(exception: MethodArgumentTypeMismatchException): ResponseEntity<AdminBatchResponses.Error> {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body<AdminBatchResponses.Error>(
            AdminBatchResponses.Error(
                "ADMIN_BATCH_INVALID_REQUEST",
                "요청 파라미터 형식을 확인해 주세요.",
                java.util.Map.of<String, Any?>("parameter", exception.getName())
            )
        )
    }

    @ExceptionHandler(MissingServletRequestParameterException::class)
    fun handleMissingParameter(exception: MissingServletRequestParameterException): ResponseEntity<AdminBatchResponses.Error> {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body<AdminBatchResponses.Error>(
            AdminBatchResponses.Error(
                "ADMIN_BATCH_INVALID_REQUEST",
                "필수 요청 파라미터를 확인해 주세요.",
                java.util.Map.of<String, Any?>("parameter", exception.getParameterName())
            )
        )
    }
}
