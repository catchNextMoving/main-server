package wcwdfu.weasel.chat.api.response;

import java.util.Map;

public record ChatErrorResponse(
    String code,
    String message,
    Map<String, Object> details
) {
}
