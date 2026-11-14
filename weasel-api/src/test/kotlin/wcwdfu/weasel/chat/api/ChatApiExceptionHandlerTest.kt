package wcwdfu.weasel.chat.api

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import org.springframework.http.ResponseEntity
import wcwdfu.weasel.chat.api.response.ChatErrorResponse
import wcwdfu.weasel.chat.service.ChatApiException

class ChatApiExceptionHandlerTest {
    private val handler = ChatApiExceptionHandler()

    @Test
    fun returnsRateLimitDetailsAndRetryAfterHeader() {
        val details = java.util.Map.of<String, Any?>("maxRequests", 20, "windowSeconds", 3600L, "retryAfterSeconds", 15L)
        val response: ResponseEntity<ChatErrorResponse> = handler.handleChatApiException(
            ChatApiException(
                HttpStatus.TOO_MANY_REQUESTS, "ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED", "Try later.", details
            )
        )

        Assertions.assertThat<HttpStatusCode?>(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
        Assertions.assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("15")
        Assertions.assertThat(response.getBody()!!.code).isEqualTo("ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED")
        Assertions.assertThat<String?, Any?>(response.getBody()!!.details).isEqualTo(details)
    }

    @Test
    fun preservesConflictResponseWithoutRetryAfter() {
        val response: ResponseEntity<ChatErrorResponse> = handler.handleChatApiException(
            ChatApiException(
                HttpStatus.CONFLICT,
                "ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED",
                "Already running.",
                java.util.Map.of<String, Any?>()
            )
        )

        Assertions.assertThat<HttpStatusCode?>(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT)
        Assertions.assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNull()
    }
}
