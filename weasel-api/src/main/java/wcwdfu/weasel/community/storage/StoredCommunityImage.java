package wcwdfu.weasel.community.storage;

import java.util.UUID;

public record StoredCommunityImage(
    UUID id,
    String storageProvider,
    String storageKey,
    String originalFileName,
    String contentType,
    long fileSizeBytes
) {
}
