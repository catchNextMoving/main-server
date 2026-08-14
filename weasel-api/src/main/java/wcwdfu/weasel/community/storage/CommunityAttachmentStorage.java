package wcwdfu.weasel.community.storage;

import org.springframework.web.multipart.MultipartFile;

public interface CommunityAttachmentStorage {
    StoredCommunityImage storeImage(Long userId, MultipartFile file);
    StoredCommunityImageContent load(String provider, String storageKey, String contentType, long fileSizeBytes);
    void delete(String provider, String storageKey);
}
