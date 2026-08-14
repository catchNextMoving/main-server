package wcwdfu.weasel.community.service;

import java.util.List;
import org.springframework.http.HttpStatus;
import wcwdfu.weasel.community.api.response.CommunityFieldError;

public class CommunityApiException extends RuntimeException {
    private final HttpStatus status;
    private final String code;
    private final List<CommunityFieldError> fieldErrors;

    public CommunityApiException(HttpStatus status, String code, String message) {
        this(status, code, message, List.of());
    }

    public CommunityApiException(HttpStatus status, String code, String message, Throwable cause) {
        super(message, cause);
        this.status = status;
        this.code = code;
        this.fieldErrors = List.of();
    }

    public CommunityApiException(
        HttpStatus status,
        String code,
        String message,
        List<CommunityFieldError> fieldErrors
    ) {
        super(message);
        this.status = status;
        this.code = code;
        this.fieldErrors = fieldErrors == null ? List.of() : List.copyOf(fieldErrors);
    }

    public HttpStatus getStatus() { return status; }
    public String getCode() { return code; }
    public List<CommunityFieldError> getFieldErrors() { return fieldErrors; }
}
