package wcwdfu.weasel.chat.api.response;

import java.util.List;
import java.util.Map;

public record ChatMessageResponse(
    Long id,
    Long threadId,
    String role,
    Integer userTurnIndex,
    String content,
    Map<String, Object> contentJson,
    List<ChatAttachmentResponse> attachments,
    long createdAt
) {
}
