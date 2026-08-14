package wcwdfu.weasel.community.api.response;

import java.util.List;

public record CommunityErrorResponse(
    String code,
    String message,
    List<CommunityFieldError> fieldErrors,
    String traceId
) {
}
