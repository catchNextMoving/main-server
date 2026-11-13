package wcwdfu.weasel.search.api

import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.HttpMediaTypeNotSupportedException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.multipart.MaxUploadSizeExceededException
import org.springframework.web.multipart.MultipartException
import org.springframework.web.multipart.support.MissingServletRequestPartException
import wcwdfu.weasel.chat.api.response.ChatErrorResponse

@RestControllerAdvice(assignableTypes = [GuestChartSearchController::class])
class GuestChartSearchExceptionHandler {
    @ExceptionHandler(
        MissingServletRequestPartException::class,
        MultipartException::class,
        HttpMediaTypeNotSupportedException::class
    )
    fun invalidUpload(exception: Exception?): ResponseEntity<ChatErrorResponse> {
        val status =
            if (exception is MaxUploadSizeExceededException) HttpStatus.PAYLOAD_TOO_LARGE else HttpStatus.BAD_REQUEST
        return ResponseEntity.status(status).header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body<ChatErrorResponse>(
                ChatErrorResponse(
                    "INVALID_REQUEST",
                    "Upload one PNG or JPEG image using the image part.",
                    java.util.Map.of<String, Any?>()
                )
            )
    }
}
