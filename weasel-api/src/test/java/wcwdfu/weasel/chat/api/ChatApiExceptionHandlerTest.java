package wcwdfu.weasel.chat.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import wcwdfu.weasel.chat.service.ChatApiException;

class ChatApiExceptionHandlerTest {

    private final ChatApiExceptionHandler handler = new ChatApiExceptionHandler();

    @Test
    void returnsRateLimitDetailsAndRetryAfterHeader() {
        var details = Map.<String, Object>of("maxRequests", 20, "windowSeconds", 3600L, "retryAfterSeconds", 15L);
        var response = handler.handleChatApiException(new ChatApiException(
            HttpStatus.TOO_MANY_REQUESTS, "ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED", "Try later.", details
        ));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("15");
        assertThat(response.getBody().code()).isEqualTo("ACCOUNT_SEARCH_RATE_LIMIT_EXCEEDED");
        assertThat(response.getBody().details()).isEqualTo(details);
    }

    @Test
    void preservesConflictResponseWithoutRetryAfter() {
        var response = handler.handleChatApiException(new ChatApiException(
            HttpStatus.CONFLICT, "ACCOUNT_CONCURRENT_SEARCH_LIMIT_EXCEEDED", "Already running.", Map.of()
        ));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isNull();
    }
}
