package wcwdfu.weasel.chat.api.response;

import java.util.List;

public record ChatMessageListResponse(
    Long threadId,
    List<ChatMessageResponse> messages,
    Long nextBeforeMessageId
) {
}
