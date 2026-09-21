package wcwdfu.weasel.admin.user.api;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import wcwdfu.weasel.admin.batch.service.AdminBatchApiException;
import wcwdfu.weasel.admin.user.api.AdminUserDirectoryResponses.Error;
import wcwdfu.weasel.admin.user.service.AdminUserDirectoryApiException;

@RestControllerAdvice(assignableTypes = AdminUserDirectoryController.class)
public class AdminUserDirectoryApiExceptionHandler {

    @ExceptionHandler(AdminUserDirectoryApiException.class)
    ResponseEntity<Error> handleDirectoryException(AdminUserDirectoryApiException exception) {
        return ResponseEntity.status(exception.getStatus()).body(new Error(
            exception.getCode(), exception.getMessage(), exception.getDetails()
        ));
    }

    @ExceptionHandler(AdminBatchApiException.class)
    ResponseEntity<Error> handleAdminException(AdminBatchApiException exception) {
        return ResponseEntity.status(exception.getStatus()).body(new Error(
            exception.getCode(), exception.getMessage(), exception.getDetails()
        ));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    ResponseEntity<Error> handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(new Error(
            "ADMIN_USER_INVALID_REQUEST",
            "요청 파라미터 형식을 확인해 주세요.",
            Map.of("parameter", exception.getName())
        ));
    }
}
