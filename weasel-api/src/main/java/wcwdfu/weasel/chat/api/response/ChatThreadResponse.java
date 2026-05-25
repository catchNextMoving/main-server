package wcwdfu.weasel.chat.api.response;

public record ChatThreadResponse(
    Long id,
    String title,
    String status,
    long messageCount,
    String lastMessagePreview,
    long lastMessageAt,
    long createdAt,
    long updatedAt
) {
}
