package wcwdfu.weasel.chat.storage;

import org.springframework.core.io.Resource;

public record StoredChatAttachmentContent(
    Resource resource,
    String mimeType,
    long fileSizeBytes
) {
}
