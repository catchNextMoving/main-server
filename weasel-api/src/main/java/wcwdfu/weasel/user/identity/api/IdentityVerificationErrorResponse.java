package wcwdfu.weasel.user.identity.api;

import java.time.Instant;
import java.util.Map;

public record IdentityVerificationErrorResponse(
    String code,
    String message,
    Map<String, Object> details,
    Instant timestamp
) {

    public static IdentityVerificationErrorResponse of(String code, String message) {
        return new IdentityVerificationErrorResponse(code, message, Map.of(), Instant.now());
    }

    public static IdentityVerificationErrorResponse of(
        String code,
        String message,
        Map<String, Object> details
    ) {
        return new IdentityVerificationErrorResponse(
            code,
            message,
            details == null ? Map.of() : details,
            Instant.now()
        );
    }
}
