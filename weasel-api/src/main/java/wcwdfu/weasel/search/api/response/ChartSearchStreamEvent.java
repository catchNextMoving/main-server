package wcwdfu.weasel.search.api.response;

import java.util.Map;

public record ChartSearchStreamEvent(
    Long requestId,
    Long threadId,
    Long userMessageId,
    Long assistantMessageId,
    String status,
    String stage,
    Map<String, Object> assistantContentJson,
    Long completedAt
) {
}
