package wcwdfu.weasel.chat.storage;

public record StoredChatAttachment(
    String type,
    String storageProvider,
    String storageKey,
    String originalFilename,
    String mimeType,
    long fileSizeBytes,
    Integer width,
    Integer height,
    String sha256
) {
}
