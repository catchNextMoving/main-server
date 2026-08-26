package wcwdfu.weasel.auth.api.response;

import java.util.Map;

public record AuthErrorResponse(
    String code,
    String message,
    Map<String, Object> details
) {
}
