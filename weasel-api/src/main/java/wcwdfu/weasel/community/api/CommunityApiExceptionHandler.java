package wcwdfu.weasel.community.api;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import wcwdfu.weasel.community.api.response.CommunityErrorResponse;
import wcwdfu.weasel.community.api.response.CommunityFieldError;
import wcwdfu.weasel.community.service.CommunityApiException;

@RestControllerAdvice(assignableTypes = CommunityController.class)
public class CommunityApiExceptionHandler {

    @ExceptionHandler(CommunityApiException.class)
    public ResponseEntity<CommunityErrorResponse> handleCommunity(
        CommunityApiException exception,
        HttpServletRequest request
    ) {
        return response(
            exception.getStatus(), exception.getCode(), exception.getMessage(), exception.getFieldErrors(), request
        );
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<CommunityErrorResponse> handleValidation(
        MethodArgumentNotValidException exception,
        HttpServletRequest request
    ) {
        List<CommunityFieldError> fields = exception.getBindingResult().getFieldErrors().stream()
            .map(error -> new CommunityFieldError(error.getField(), error.getDefaultMessage()))
            .toList();
        return response(
            HttpStatus.BAD_REQUEST,
            "COMMUNITY_INVALID_REQUEST",
            "입력값을 확인해 주세요.",
            fields,
            request
        );
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<CommunityErrorResponse> handleUploadSize(
        MaxUploadSizeExceededException exception,
        HttpServletRequest request
    ) {
        return response(
            HttpStatus.CONTENT_TOO_LARGE,
            "COMMUNITY_IMAGE_TOO_LARGE",
            "이미지는 10MB를 초과할 수 없습니다.",
            List.of(),
            request
        );
    }

    @ExceptionHandler({
        HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class,
        MissingServletRequestParameterException.class,
        MissingServletRequestPartException.class
    })
    public ResponseEntity<CommunityErrorResponse> handleMalformedRequest(
        Exception exception,
        HttpServletRequest request
    ) {
        return response(
            HttpStatus.BAD_REQUEST,
            "COMMUNITY_INVALID_REQUEST",
            "요청 형식을 확인해 주세요.",
            List.of(),
            request
        );
    }

    private ResponseEntity<CommunityErrorResponse> response(
        HttpStatus status,
        String code,
        String message,
        List<CommunityFieldError> fields,
        HttpServletRequest request
    ) {
        String traceId = CommunityTraceIds.resolve(request);
        return ResponseEntity.status(status)
            .header("X-Request-Id", traceId)
            .body(new CommunityErrorResponse(code, message, fields, traceId));
    }
}
