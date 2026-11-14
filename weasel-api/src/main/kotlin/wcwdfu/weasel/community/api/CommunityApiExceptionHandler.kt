package wcwdfu.weasel.community.api

import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.validation.FieldError
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.support.MissingServletRequestPartException
import wcwdfu.weasel.community.api.response.CommunityErrorResponse
import wcwdfu.weasel.community.api.response.CommunityFieldError
import wcwdfu.weasel.community.service.CommunityApiException

@RestControllerAdvice(assignableTypes = [CommunityController::class])
class CommunityApiExceptionHandler {
    @ExceptionHandler(CommunityApiException::class)
    fun handleCommunity(
        exception: CommunityApiException,
        request: HttpServletRequest
    ): ResponseEntity<CommunityErrorResponse> {
        return response(
            exception.status, exception.code, exception.message, exception.fieldErrors, request
        )
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidation(
        exception: MethodArgumentNotValidException,
        request: HttpServletRequest
    ): ResponseEntity<CommunityErrorResponse> {
        val fields = exception.getBindingResult().getFieldErrors().stream()
            .map<CommunityFieldError> { error: FieldError ->
                CommunityFieldError(
                    error.getField(),
                    error.getDefaultMessage()
                )
            }
            .toList()
        return response(
            HttpStatus.BAD_REQUEST,
            "COMMUNITY_INVALID_REQUEST",
            "입력값을 확인해 주세요.",
            fields,
            request
        )
    }

    @ExceptionHandler(MaxUploadSizeExceededException::class)
    fun handleUploadSize(
        exception: MaxUploadSizeExceededException?,
        request: HttpServletRequest
    ): ResponseEntity<CommunityErrorResponse> {
        return response(
            HttpStatus.CONTENT_TOO_LARGE,
            "COMMUNITY_IMAGE_TOO_LARGE",
            "이미지는 10MB를 초과할 수 없습니다.",
            mutableListOf<CommunityFieldError>(),
            request
        )
    }

    @ExceptionHandler(
        HttpMessageNotReadableException::class,
        MethodArgumentTypeMismatchException::class,
        MissingServletRequestParameterException::class,
        MissingServletRequestPartException::class
    )
    fun handleMalformedRequest(
        exception: Exception?,
        request: HttpServletRequest
    ): ResponseEntity<CommunityErrorResponse> {
        return response(
            HttpStatus.BAD_REQUEST,
            "COMMUNITY_INVALID_REQUEST",
            "요청 형식을 확인해 주세요.",
            mutableListOf<CommunityFieldError>(),
            request
        )
    }

    private fun response(
        status: HttpStatus,
        code: String?,
        message: String?,
        fields: MutableList<CommunityFieldError>?,
        request: HttpServletRequest
    ): ResponseEntity<CommunityErrorResponse> {
        val traceId = CommunityTraceIds.resolve(request)
        return ResponseEntity.status(status)
            .header("X-Request-Id", traceId!!)
            .body<CommunityErrorResponse>(CommunityErrorResponse(code, message, fields, traceId))
    }
}
