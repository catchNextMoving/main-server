package wcwdfu.weasel.chat.api

import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import wcwdfu.weasel.chat.api.response.ChatErrorResponse
import wcwdfu.weasel.chat.service.ChatApiException
import wcwdfu.weasel.search.api.ChartSearchController
import wcwdfu.weasel.search.api.GuestChartSearchController

@RestControllerAdvice(assignableTypes = [ChatController::class, ChartSearchController::class, GuestChartSearchController::class])
class ChatApiExceptionHandler {
    @ExceptionHandler(ChatApiException::class)
    fun handleChatApiException(exception: ChatApiException): ResponseEntity<ChatErrorResponse> {
        val response = ResponseEntity.status(exception.status)
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .contentType(MediaType.APPLICATION_JSON)
        val retryAfter = exception.details?.get("retryAfterSeconds")
        if ((exception.status == HttpStatus.TOO_MANY_REQUESTS
                    || exception.status == HttpStatus.SERVICE_UNAVAILABLE)
            && retryAfter is Number
        ) { response.header(HttpHeaders.RETRY_AFTER, retryAfter.toLong().toString()) }
        return response.body<ChatErrorResponse>(
            ChatErrorResponse(
                exception.code,
                exception.message,
                exception.details
            )
        )
    }
}
