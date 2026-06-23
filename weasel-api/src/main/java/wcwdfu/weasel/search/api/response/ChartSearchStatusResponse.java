package wcwdfu.weasel.search.api.response;

import java.util.Map;

public record ChartSearchStatusResponse(
    Long requestId,
    Long threadId,
    Long userMessageId,
    Long assistantMessageId,
    String status,
    String stage,
    String searchMode,
    Map<String, Object> assistantContentJson,
    String errorCode,
    String errorMessage,
    long createdAt,
    Long completedAt
) {
}
