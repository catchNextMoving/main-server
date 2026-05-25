package wcwdfu.weasel.search.api.response;

import java.util.Map;

public record ChartSearchResponse(
    Long requestId,
    Long threadId,
    Long userMessageId,
    Long assistantMessageId,
    String status,
    String searchMode,
    String message,
    Integer requestedResultLimit,
    Integer requestedResultOffset,
    ChartSearchResultSetResponse resultSet,
    Map<String, Object> detectedMetadata,
    Map<String, Object> interpretedIntent,
    String errorCode,
    String errorMessage,
    long createdAt,
    Long completedAt
) {
}
