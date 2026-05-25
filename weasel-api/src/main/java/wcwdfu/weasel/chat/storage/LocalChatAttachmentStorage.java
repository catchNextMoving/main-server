package wcwdfu.weasel.chat.storage;

import java.awt.image.BufferedImage;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import wcwdfu.weasel.chat.service.ChatApiException;

@Service
@ConditionalOnProperty(
    name = "app.chat.attachment-storage.type",
    havingValue = "local",
    matchIfMissing = true
)
public class LocalChatAttachmentStorage implements ChatAttachmentStorage {

    private static final String PROVIDER = "LOCAL";
    private static final long DEFAULT_MAX_IMAGE_BYTES = 10L * 1024L * 1024L;

    private final Path basePath;
    private final long maxImageBytes;

    public LocalChatAttachmentStorage(
        @Value("${app.chat.attachment-storage.local.base-path:storage/chat-attachments}") String basePath,
        @Value("${app.chat.attachment-storage.max-image-bytes:10485760}") long maxImageBytes
    ) {
        this.basePath = Path.of(basePath).toAbsolutePath().normalize();
        this.maxImageBytes = maxImageBytes > 0 ? maxImageBytes : DEFAULT_MAX_IMAGE_BYTES;
    }

    @Override
    public StoredChatAttachment storeImage(Long userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw invalidRequest("Image file is required.", Map.of("parameter", "file"));
        }
        if (file.getSize() > maxImageBytes) {
            throw invalidRequest("Image file is too large.", Map.of("maxImageBytes", maxImageBytes));
        }

        String mimeType = file.getContentType();
        if (mimeType == null || !mimeType.toLowerCase(Locale.ROOT).startsWith("image/")) {
            throw invalidRequest("Only image attachments are supported.", Map.of("mimeType", mimeType));
        }

        String originalFilename = file.getOriginalFilename();
        String extension = extension(originalFilename, mimeType);
        String date = LocalDate.now().format(DateTimeFormatter.BASIC_ISO_DATE);
        String storageKey = "users/%d/%s/%s%s".formatted(userId, date, UUID.randomUUID(), extension);
        Path target = resolveStorageKey(storageKey);

        try {
            Files.createDirectories(target.getParent());
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (InputStream input = new DigestInputStream(file.getInputStream(), digest)) {
                Files.copy(input, target);
            }
            ImageSize imageSize = imageSize(target);
            return new StoredChatAttachment(
                "IMAGE",
                PROVIDER,
                storageKey,
                originalFilename,
                mimeType,
                Files.size(target),
                imageSize.width(),
                imageSize.height(),
                HexFormat.of().formatHex(digest.digest())
            );
        } catch (Exception exception) {
            throw new ChatApiException(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "CHAT_ATTACHMENT_STORE_FAILED",
                "Failed to store chat attachment.",
                Map.of("storageProvider", PROVIDER)
            );
        }
    }

    @Override
    public StoredChatAttachmentContent load(
        String storageProvider,
        String storageKey,
        String mimeType,
        long fileSizeBytes
    ) {
        if (!PROVIDER.equalsIgnoreCase(storageProvider)) {
            throw new ChatApiException(
                HttpStatus.BAD_REQUEST,
                "CHAT_ATTACHMENT_STORAGE_UNSUPPORTED",
                "Attachment storage provider is not supported by this server.",
                Map.of("storageProvider", storageProvider)
            );
        }

        Path path = resolveStorageKey(storageKey);
        if (!Files.exists(path) || !Files.isRegularFile(path)) {
            throw new ChatApiException(
                HttpStatus.NOT_FOUND,
                "CHAT_ATTACHMENT_NOT_FOUND",
                "Chat attachment file was not found.",
                Map.of("storageKey", storageKey)
            );
        }

        try {
            Resource resource = new UrlResource(path.toUri());
            return new StoredChatAttachmentContent(resource, mimeType, fileSizeBytes);
        } catch (MalformedURLException exception) {
            throw new ChatApiException(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "CHAT_ATTACHMENT_READ_FAILED",
                "Failed to read chat attachment.",
                Map.of("storageProvider", PROVIDER)
            );
        }
    }

    @Override
    public void delete(String storageProvider, String storageKey) {
        if (!PROVIDER.equalsIgnoreCase(storageProvider)) {
            return;
        }
        try {
            Files.deleteIfExists(resolveStorageKey(storageKey));
        } catch (Exception ignored) {
            // Best-effort cleanup. The DB transaction outcome must not depend on file cleanup.
        }
    }

    private Path resolveStorageKey(String storageKey) {
        if (storageKey == null || storageKey.isBlank()) {
            throw invalidRequest("storageKey is required.", Map.of("parameter", "storageKey"));
        }
        Path resolved = basePath.resolve(storageKey).normalize();
        if (!resolved.startsWith(basePath)) {
            throw invalidRequest("Invalid storageKey.", Map.of("parameter", "storageKey"));
        }
        return resolved;
    }

    private String extension(String originalFilename, String mimeType) {
        String lowerName = originalFilename == null ? "" : originalFilename.toLowerCase(Locale.ROOT);
        int dotIndex = lowerName.lastIndexOf('.');
        if (dotIndex >= 0 && dotIndex < lowerName.length() - 1) {
            String ext = lowerName.substring(dotIndex);
            if (ext.length() <= 10 && ext.matches("\\.[a-z0-9]+")) {
                return ext;
            }
        }
        return switch (mimeType.toLowerCase(Locale.ROOT)) {
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            case "image/gif" -> ".gif";
            default -> ".jpg";
        };
    }

    private ImageSize imageSize(Path path) {
        try {
            BufferedImage image = ImageIO.read(path.toFile());
            if (image == null) {
                return new ImageSize(null, null);
            }
            return new ImageSize(image.getWidth(), image.getHeight());
        } catch (Exception exception) {
            return new ImageSize(null, null);
        }
    }

    private ChatApiException invalidRequest(String message, Map<String, Object> details) {
        return new ChatApiException(
            HttpStatus.BAD_REQUEST,
            "CHAT_INVALID_REQUEST",
            message,
            details
        );
    }

    private record ImageSize(
        Integer width,
        Integer height
    ) {
    }
}
