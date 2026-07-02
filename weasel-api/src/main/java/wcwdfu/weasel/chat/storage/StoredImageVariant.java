package wcwdfu.weasel.chat.storage;

public record StoredImageVariant(
    String storageProvider,
    String storageKey,
    String filename,
    String mimeType,
    long fileSizeBytes,
    Integer width,
    Integer height,
    String sha256
) {
}
