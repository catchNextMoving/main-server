package wcwdfu.weasel.chat.storage;

import org.springframework.web.multipart.MultipartFile;

public interface ChatAttachmentStorage {

    StoredChatAttachment storeImage(Long userId, MultipartFile file, ImageStorageOptions options);

    StoredChatAttachmentContent load(String storageProvider, String storageKey, String mimeType, long fileSizeBytes);

    void delete(String storageProvider, String storageKey);
}
