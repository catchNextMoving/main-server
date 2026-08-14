package wcwdfu.weasel.community.storage;

import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import wcwdfu.weasel.community.service.CommunityApiException;

@Service
@ConditionalOnProperty(
    name = "app.community.attachment-storage.type",
    havingValue = "local",
    matchIfMissing = true
)
public class LocalCommunityAttachmentStorage implements CommunityAttachmentStorage {
    private static final String PROVIDER = "LOCAL";
    private final Path basePath;
    private final long maxImageBytes;

    public LocalCommunityAttachmentStorage(
        @Value("${app.community.attachment-storage.local.base-path:storage}") String basePath,
        @Value("${app.community.attachment-storage.max-image-bytes:10485760}") long maxImageBytes
    ) {
        this.basePath = Path.of(basePath).toAbsolutePath().normalize();
        this.maxImageBytes = maxImageBytes > 0 ? maxImageBytes : 10L * 1024L * 1024L;
    }

    @Override
    public StoredCommunityImage storeImage(Long userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new CommunityApiException(HttpStatus.BAD_REQUEST, "COMMUNITY_IMAGE_REQUIRED", "이미지 파일이 필요합니다.");
        }
        if (file.getSize() > maxImageBytes) {
            throw new CommunityApiException(
                HttpStatus.CONTENT_TOO_LARGE,
                "COMMUNITY_IMAGE_TOO_LARGE",
                "이미지는 10MB를 초과할 수 없습니다."
            );
        }
        String contentType = normalizeContentType(file.getContentType());
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (Exception exception) {
            throw storageFailure();
        }
        if (!signatureMatches(contentType, bytes)) {
            throw new CommunityApiException(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "COMMUNITY_IMAGE_TYPE_UNSUPPORTED",
                "JPEG, PNG, WebP 이미지만 업로드할 수 있습니다."
            );
        }

        UUID id = UUID.randomUUID();
        LocalDate today = LocalDate.now();
        String storageKey = "community-attachments/%d/%02d/%d/%s.%s".formatted(
            today.getYear(), today.getMonthValue(), userId, id, extension(contentType)
        );
        Path target = resolve(storageKey);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, bytes);
            return new StoredCommunityImage(
                id,
                PROVIDER,
                storageKey,
                safeFileName(file.getOriginalFilename()),
                contentType,
                bytes.length
            );
        } catch (Exception exception) {
            try {
                Files.deleteIfExists(target);
            } catch (Exception cleanupException) {
                exception.addSuppressed(cleanupException);
            }
            throw storageFailure(exception);
        }
    }

    @Override
    public StoredCommunityImageContent load(
        String provider,
        String storageKey,
        String contentType,
        long fileSizeBytes
    ) {
        if (!PROVIDER.equalsIgnoreCase(provider)) {
            throw new CommunityApiException(
                HttpStatus.BAD_REQUEST,
                "COMMUNITY_IMAGE_STORAGE_UNSUPPORTED",
                "지원하지 않는 이미지 저장소입니다."
            );
        }
        Path path = resolve(storageKey);
        if (!Files.isRegularFile(path)) {
            throw new CommunityApiException(HttpStatus.NOT_FOUND, "COMMUNITY_IMAGE_NOT_FOUND", "이미지를 찾을 수 없습니다.");
        }
        try {
            Resource resource = new UrlResource(path.toUri());
            return new StoredCommunityImageContent(resource, contentType, fileSizeBytes);
        } catch (MalformedURLException exception) {
            throw storageFailure();
        }
    }

    @Override
    public void delete(String provider, String storageKey) {
        if (!PROVIDER.equalsIgnoreCase(provider)) {
            throw new CommunityStorageException("Unsupported community storage provider: " + provider);
        }
        try {
            Files.deleteIfExists(resolve(storageKey));
        } catch (Exception exception) {
            throw new CommunityStorageException("Failed to delete community image: " + storageKey, exception);
        }
    }

    private String normalizeContentType(String value) {
        String normalized = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "image/jpeg", "image/png", "image/webp" -> normalized;
            default -> throw new CommunityApiException(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "COMMUNITY_IMAGE_TYPE_UNSUPPORTED",
                "JPEG, PNG, WebP 이미지만 업로드할 수 있습니다."
            );
        };
    }

    private boolean signatureMatches(String contentType, byte[] bytes) {
        return switch (contentType) {
            case "image/jpeg" -> bytes.length >= 3 && unsigned(bytes[0]) == 0xff
                && unsigned(bytes[1]) == 0xd8 && unsigned(bytes[2]) == 0xff;
            case "image/png" -> bytes.length >= 8 && unsigned(bytes[0]) == 0x89
                && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G'
                && unsigned(bytes[4]) == 0x0d && unsigned(bytes[5]) == 0x0a
                && unsigned(bytes[6]) == 0x1a && unsigned(bytes[7]) == 0x0a;
            case "image/webp" -> bytes.length >= 12 && bytes[0] == 'R' && bytes[1] == 'I'
                && bytes[2] == 'F' && bytes[3] == 'F' && bytes[8] == 'W'
                && bytes[9] == 'E' && bytes[10] == 'B' && bytes[11] == 'P';
            default -> false;
        };
    }

    private int unsigned(byte value) { return value & 0xff; }
    private String extension(String contentType) {
        return switch (contentType) { case "image/jpeg" -> "jpg"; case "image/png" -> "png"; default -> "webp"; };
    }

    private String safeFileName(String value) {
        String normalized = value == null ? "image" : value.replace('\\', '/');
        normalized = normalized.substring(normalized.lastIndexOf('/') + 1).trim();
        if (normalized.isEmpty()) normalized = "image";
        return normalized.length() > 255 ? normalized.substring(normalized.length() - 255) : normalized;
    }

    private Path resolve(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) throw storageFailure();
        Path resolved = basePath.resolve(storageKey).normalize();
        if (!resolved.startsWith(basePath)) throw storageFailure();
        return resolved;
    }

    private CommunityApiException storageFailure() {
        return new CommunityApiException(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "COMMUNITY_IMAGE_STORAGE_FAILED",
            "이미지를 저장하거나 읽지 못했습니다."
        );
    }

    private CommunityApiException storageFailure(Throwable cause) {
        return new CommunityApiException(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "COMMUNITY_IMAGE_STORAGE_FAILED",
            "이미지를 저장하거나 읽지 못했습니다.",
            cause
        );
    }
}
