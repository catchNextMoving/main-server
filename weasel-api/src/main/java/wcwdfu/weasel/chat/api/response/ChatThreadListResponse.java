package wcwdfu.weasel.chat.api.response;

import java.util.List;

public record ChatThreadListResponse(
    List<ChatThreadResponse> threads,
    Long nextBeforeLastMessageAt,
    Long nextBeforeThreadId
) {
}
