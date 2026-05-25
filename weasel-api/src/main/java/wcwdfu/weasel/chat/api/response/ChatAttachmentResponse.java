package wcwdfu.weasel.chat.api.response;

import java.util.Map;

public record ChatAttachmentResponse(
    Long id,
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
    String contentUrl,
    long createdAt
) {
}
