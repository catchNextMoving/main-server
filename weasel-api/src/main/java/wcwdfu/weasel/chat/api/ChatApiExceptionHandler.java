package wcwdfu.weasel.chat.api;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import wcwdfu.weasel.chat.api.response.ChatErrorResponse;
import wcwdfu.weasel.chat.service.ChatApiException;

@RestControllerAdvice(assignableTypes = ChatController.class)
public class ChatApiExceptionHandler {

    @ExceptionHandler(ChatApiException.class)
    public ResponseEntity<ChatErrorResponse> handleChatApiException(ChatApiException exception) {
        return ResponseEntity
            .status(exception.getStatus())
            .body(new ChatErrorResponse(
                exception.getCode(),
                exception.getMessage(),
                exception.getDetails()
            ));
    }
}
