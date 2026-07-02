package wcwdfu.weasel.chat.storage;

import java.util.List;
import java.util.Map;

public record StoredChatAttachment(
    String type,
    String storageProvider,
    String storageKey,
    String originalFilename,
    String mimeType,
    long fileSizeBytes,
    Integer width,
    Integer height,
    String sha256,
    Map<String, Object> metadataJson,
    List<String> storageKeys,
    StoredImageVariant highQualityVariant
) {
}
