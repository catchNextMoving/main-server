package wcwdfu.weasel.community.storage;

import org.springframework.core.io.Resource;

public record StoredCommunityImageContent(Resource resource, String contentType, long fileSizeBytes) {
}
