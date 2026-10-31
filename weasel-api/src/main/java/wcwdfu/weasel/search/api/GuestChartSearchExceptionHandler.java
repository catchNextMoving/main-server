package wcwdfu.weasel.search.api;

import java.util.Map;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import wcwdfu.weasel.chat.api.response.ChatErrorResponse;

@RestControllerAdvice(assignableTypes = GuestChartSearchController.class)
public class GuestChartSearchExceptionHandler {
    @ExceptionHandler({MissingServletRequestPartException.class, MultipartException.class, HttpMediaTypeNotSupportedException.class})
    public ResponseEntity<ChatErrorResponse> invalidUpload(Exception exception) {
        HttpStatus status = exception instanceof MaxUploadSizeExceededException ? HttpStatus.PAYLOAD_TOO_LARGE : HttpStatus.BAD_REQUEST;
        return ResponseEntity.status(status).header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(new ChatErrorResponse("INVALID_REQUEST", "Upload one PNG or JPEG image using the image part.", Map.of()));
    }
}
