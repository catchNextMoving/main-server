package wcwdfu.weasel.payment.api;

import java.time.Instant;
import java.util.Map;

public record PaymentErrorResponse(
    String code,
    String message,
    Map<String, Object> details,
    Instant timestamp
) {

    public static PaymentErrorResponse of(String code, String message) {
        return new PaymentErrorResponse(code, message, Map.of(), Instant.now());
    }

    public static PaymentErrorResponse of(String code, String message, Map<String, Object> details) {
        return new PaymentErrorResponse(code, message, details == null ? Map.of() : details, Instant.now());
    }
}
