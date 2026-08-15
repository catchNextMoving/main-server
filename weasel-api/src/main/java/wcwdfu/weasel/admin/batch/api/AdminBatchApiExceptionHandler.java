package wcwdfu.weasel.admin.batch.api;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import wcwdfu.weasel.admin.batch.api.response.AdminBatchResponses.Error;
import wcwdfu.weasel.admin.batch.service.AdminBatchApiException;

@RestControllerAdvice(assignableTypes = AdminBatchController.class)
public class AdminBatchApiExceptionHandler {

    @ExceptionHandler(AdminBatchApiException.class)
    public ResponseEntity<Error> handleAdminBatchApiException(AdminBatchApiException exception) {
        return ResponseEntity.status(exception.getStatus()).body(new Error(
            exception.getCode(),
            exception.getMessage(),
            exception.getDetails()
        ));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Error> handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new Error(
            "ADMIN_BATCH_INVALID_REQUEST",
            "요청 파라미터 형식을 확인해 주세요.",
            Map.of("parameter", exception.getName())
        ));
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Error> handleMissingParameter(MissingServletRequestParameterException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new Error(
            "ADMIN_BATCH_INVALID_REQUEST",
            "필수 요청 파라미터를 확인해 주세요.",
            Map.of("parameter", exception.getParameterName())
        ));
    }
}
