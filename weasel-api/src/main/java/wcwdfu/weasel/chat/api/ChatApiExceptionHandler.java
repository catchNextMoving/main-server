package wcwdfu.weasel.chat.api;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import wcwdfu.weasel.chat.api.response.ChatErrorResponse;
import wcwdfu.weasel.chat.service.ChatApiException;
import wcwdfu.weasel.search.api.ChartSearchController;
import wcwdfu.weasel.search.api.GuestChartSearchController;

@RestControllerAdvice(assignableTypes = {ChatController.class, ChartSearchController.class, GuestChartSearchController.class})
public class ChatApiExceptionHandler {

    @ExceptionHandler(ChatApiException.class)
    public ResponseEntity<ChatErrorResponse> handleChatApiException(ChatApiException exception) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(exception.getStatus())
            .header(HttpHeaders.CACHE_CONTROL, "no-store")
            .contentType(MediaType.APPLICATION_JSON);
        if ((exception.getStatus() == HttpStatus.TOO_MANY_REQUESTS
            || exception.getStatus() == HttpStatus.SERVICE_UNAVAILABLE)
            && exception.getDetails().get("retryAfterSeconds") instanceof Number retryAfter) {
            response.header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter.longValue()));
        }
        return response.body(new ChatErrorResponse(
            exception.getCode(),
            exception.getMessage(),
            exception.getDetails()
        ));
    }
}
