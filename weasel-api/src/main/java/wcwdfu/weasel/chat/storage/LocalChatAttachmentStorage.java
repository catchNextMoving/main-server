package wcwdfu.weasel.chat.storage;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageOutputStream;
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
    private static final long DEFAULT_MAX_IMAGE_BYTES = 8L * 1024L * 1024L;
    private static final long DEFAULT_MAX_PIXEL_COUNT = 16_000_000L;
    private static final int DEFAULT_DISPLAY_LONG_EDGE = 1920;
    private static final int DEFAULT_DISPLAY_JPEG_QUALITY = 86;
    private static final long DEFAULT_DISPLAY_TARGET_BYTES = 500L * 1024L;
    private static final long DEFAULT_DISPLAY_MAX_BYTES = 700L * 1024L;
    private static final int DEFAULT_PREVIEW_LONG_EDGE = 512;
    private static final int DEFAULT_PREVIEW_JPEG_QUALITY = 76;
    private static final long DEFAULT_PREVIEW_TARGET_BYTES = 100L * 1024L;
    private static final long DEFAULT_PREVIEW_MAX_BYTES = 150L * 1024L;

    private final Path basePath;
    private final long maxImageBytes;
    private final long maxPixelCount;
    private final int displayLongEdge;
    private final float displayJpegQuality;
    private final long displayTargetBytes;
    private final long displayMaxBytes;
    private final int previewLongEdge;
    private final float previewJpegQuality;
    private final long previewTargetBytes;
    private final long previewMaxBytes;

    public LocalChatAttachmentStorage(
        @Value("${app.chat.attachment-storage.local.base-path:storage/chat-attachments}") String basePath,
        @Value("${app.chat.attachment-storage.max-image-bytes:8388608}") long maxImageBytes,
        @Value("${app.chat.attachment-storage.max-pixel-count:16000000}") long maxPixelCount,
        @Value("${app.chat.attachment-storage.display-long-edge:1920}") int displayLongEdge,
        @Value("${app.chat.attachment-storage.display-jpeg-quality:86}") int displayJpegQuality,
        @Value("${app.chat.attachment-storage.display-target-bytes:512000}") long displayTargetBytes,
        @Value("${app.chat.attachment-storage.display-max-bytes:716800}") long displayMaxBytes,
        @Value("${app.chat.attachment-storage.preview-long-edge:512}") int previewLongEdge,
        @Value("${app.chat.attachment-storage.preview-jpeg-quality:76}") int previewJpegQuality,
        @Value("${app.chat.attachment-storage.preview-target-bytes:102400}") long previewTargetBytes,
        @Value("${app.chat.attachment-storage.preview-max-bytes:153600}") long previewMaxBytes
    ) {
        this.basePath = Path.of(basePath).toAbsolutePath().normalize();
        this.maxImageBytes = maxImageBytes > 0 ? maxImageBytes : DEFAULT_MAX_IMAGE_BYTES;
        this.maxPixelCount = maxPixelCount > 0 ? maxPixelCount : DEFAULT_MAX_PIXEL_COUNT;
        this.displayLongEdge = displayLongEdge > 0 ? displayLongEdge : DEFAULT_DISPLAY_LONG_EDGE;
        this.displayJpegQuality = quality(displayJpegQuality, DEFAULT_DISPLAY_JPEG_QUALITY);
        this.displayTargetBytes = displayTargetBytes > 0 ? displayTargetBytes : DEFAULT_DISPLAY_TARGET_BYTES;
        this.displayMaxBytes = displayMaxBytes > 0 ? displayMaxBytes : DEFAULT_DISPLAY_MAX_BYTES;
        this.previewLongEdge = previewLongEdge > 0 ? previewLongEdge : DEFAULT_PREVIEW_LONG_EDGE;
        this.previewJpegQuality = quality(previewJpegQuality, DEFAULT_PREVIEW_JPEG_QUALITY);
        this.previewTargetBytes = previewTargetBytes > 0 ? previewTargetBytes : DEFAULT_PREVIEW_TARGET_BYTES;
        this.previewMaxBytes = previewMaxBytes > 0 ? previewMaxBytes : DEFAULT_PREVIEW_MAX_BYTES;
    }

    @Override
    public StoredChatAttachment storeImage(Long userId, MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw invalidRequest("Image file is required.", Map.of("parameter", "file"));
        }
        if (file.getSize() > maxImageBytes) {
            throw invalidRequest("Image file is too large.", Map.of("maxImageBytes", maxImageBytes));
        }

        String originalMimeType = normalizedMimeType(file.getContentType());
        if (!isSupportedMimeType(originalMimeType)) {
            throw invalidRequest("Only PNG and JPEG image attachments are supported.", Map.of("mimeType", file.getContentType()));
        }

        List<String> writtenStorageKeys = new ArrayList<>();
        try (InputStream input = file.getInputStream()) {
            BufferedImage originalImage = decode(input, originalMimeType);

            int originalWidth = originalImage.getWidth();
            int originalHeight = originalImage.getHeight();
            long pixelCount = Math.multiplyExact((long) originalWidth, (long) originalHeight);
            if (pixelCount > maxPixelCount) {
                throw invalidRequest(
                    "Image dimensions are too large.",
                    Map.of("maxPixelCount", maxPixelCount, "pixelCount", pixelCount)
                );
            }

            String attachmentUuid = UUIDHolder.random();
            LocalDate now = LocalDate.now();
            String baseStorageKey = "chat-attachments/%s/%s/%d/%s".formatted(
                now.format(DateTimeFormatter.ofPattern("yyyy")),
                now.format(DateTimeFormatter.ofPattern("MM")),
                userId,
                attachmentUuid
            );

            EncodedImage display = encodeJpegWithinBudget(
                originalImage,
                longEdgeCandidates(displayLongEdge, 1600, 1280),
                qualityCandidates(displayJpegQuality, 0.82f, 0.78f, 0.74f),
                displayTargetBytes,
                displayMaxBytes,
                "display"
            );
            EncodedImage preview = encodeJpegWithinBudget(
                originalImage,
                longEdgeCandidates(previewLongEdge, 384),
                qualityCandidates(previewJpegQuality, 0.70f, 0.64f),
                previewTargetBytes,
                previewMaxBytes,
                "preview"
            );

            String displayStorageKey = baseStorageKey + "/display.jpg";
            String previewStorageKey = baseStorageKey + "/preview.jpg";
            write(displayStorageKey, display.bytes());
            writtenStorageKeys.add(displayStorageKey);
            write(previewStorageKey, preview.bytes());
            writtenStorageKeys.add(previewStorageKey);

            Map<String, Object> metadataJson = metadataJson(
                file,
                originalMimeType,
                originalWidth,
                originalHeight,
                displayStorageKey,
                display,
                previewStorageKey,
                preview
            );

            return new StoredChatAttachment(
                "IMAGE",
                PROVIDER,
                displayStorageKey,
                file.getOriginalFilename(),
                display.mimeType(),
                display.fileSizeBytes(),
                display.width(),
                display.height(),
                display.sha256(),
                metadataJson,
                List.copyOf(writtenStorageKeys)
            );
        } catch (ChatApiException exception) {
            deleteWritten(writtenStorageKeys);
            throw exception;
        } catch (Exception exception) {
            deleteWritten(writtenStorageKeys);
            throw new ChatApiException(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "CHAT_ATTACHMENT_STORE_FAILED",
                "Failed to store chat attachment.",
                Map.of("storageProvider", PROVIDER)
            );
        }
    }

    private BufferedImage decode(InputStream input, String mimeType) {
        try {
            BufferedImage image = ImageIO.read(input);
            if (image == null) {
                throw invalidRequest("Image file could not be decoded.", Map.of("mimeType", mimeType));
            }
            return image;
        } catch (ChatApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw invalidRequest("Image file could not be decoded.", Map.of("mimeType", mimeType));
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

    private void deleteWritten(List<String> storageKeys) {
        for (String storageKey : storageKeys) {
            delete(PROVIDER, storageKey);
        }
    }

    private void write(String storageKey, byte[] bytes) throws Exception {
        Path target = resolveStorageKey(storageKey);
        Files.createDirectories(target.getParent());
        Files.write(target, bytes);
    }

    private Map<String, Object> metadataJson(
        MultipartFile file,
        String originalMimeType,
        int originalWidth,
        int originalHeight,
        String displayStorageKey,
        EncodedImage display,
        String previewStorageKey,
        EncodedImage preview
    ) {
        Map<String, Object> source = new LinkedHashMap<>();
        source.put("originalFilename", file.getOriginalFilename());
        source.put("originalMimeType", originalMimeType);
        source.put("originalFileSizeBytes", file.getSize());
        source.put("originalWidth", originalWidth);
        source.put("originalHeight", originalHeight);

        Map<String, Object> variants = new LinkedHashMap<>();
        variants.put("display", variantMetadata(displayStorageKey, display));
        variants.put("preview", variantMetadata(previewStorageKey, preview));

        Map<String, Object> metadataJson = new LinkedHashMap<>();
        metadataJson.put("source", source);
        metadataJson.put("variants", variants);
        return metadataJson;
    }

    private Map<String, Object> variantMetadata(String storageKey, EncodedImage image) {
        Map<String, Object> metadata = new LinkedHashMap<>();
        metadata.put("storageKey", storageKey);
        metadata.put("mimeType", image.mimeType());
        metadata.put("width", image.width());
        metadata.put("height", image.height());
        metadata.put("fileSizeBytes", image.fileSizeBytes());
        metadata.put("sha256", image.sha256());
        return metadata;
    }

    private EncodedImage encodeJpegWithinBudget(
        BufferedImage source,
        int[] longEdgeCandidates,
        float[] qualityCandidates,
        long targetBytes,
        long maxBytes,
        String variant
    ) throws Exception {
        EncodedImage firstUnderMax = null;
        EncodedImage smallest = null;
        for (int longEdge : longEdgeCandidates) {
            BufferedImage resized = resize(source, longEdge);
            for (float jpegQuality : qualityCandidates) {
                EncodedImage encoded = encode(resized, ImageFormat.JPEG, jpegQuality);
                if (smallest == null || encoded.fileSizeBytes() < smallest.fileSizeBytes()) {
                    smallest = encoded;
                }
                if (encoded.fileSizeBytes() <= targetBytes) {
                    return encoded;
                }
                if (firstUnderMax == null && encoded.fileSizeBytes() <= maxBytes) {
                    firstUnderMax = encoded;
                }
            }
        }
        if (firstUnderMax != null) {
            return firstUnderMax;
        }
        long smallestBytes = smallest == null ? 0 : smallest.fileSizeBytes();
        throw invalidRequest(
            "Processed image variant is too large.",
            Map.of("variant", variant, "maxBytes", maxBytes, "fileSizeBytes", smallestBytes)
        );
    }

    private EncodedImage encode(BufferedImage image, ImageFormat format, float jpegQuality) throws Exception {
        byte[] bytes = switch (format) {
            case PNG -> writePng(image);
            case JPEG -> writeJpeg(image, jpegQuality);
        };
        return new EncodedImage(
            bytes,
            format.mimeType(),
            image.getWidth(),
            image.getHeight(),
            bytes.length,
            sha256(bytes)
        );
    }

    private byte[] writePng(BufferedImage image) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        if (!ImageIO.write(image, "png", output)) {
            throw new IllegalStateException("PNG writer was not found.");
        }
        return output.toByteArray();
    }

    private byte[] writeJpeg(BufferedImage image, float jpegQuality) throws Exception {
        BufferedImage rgbImage = new BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = rgbImage.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, rgbImage.getWidth(), rgbImage.getHeight());
            graphics.drawImage(image, 0, 0, null);
        } finally {
            graphics.dispose();
        }

        Iterator<ImageWriter> writers = ImageIO.getImageWritersByFormatName("jpg");
        if (!writers.hasNext()) {
            throw new IllegalStateException("JPEG writer was not found.");
        }
        ImageWriter writer = writers.next();
        try (ByteArrayOutputStream output = new ByteArrayOutputStream();
             ImageOutputStream imageOutput = ImageIO.createImageOutputStream(output)) {
            ImageWriteParam writeParam = writer.getDefaultWriteParam();
            writeParam.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            writeParam.setCompressionQuality(jpegQuality);
            writer.setOutput(imageOutput);
            writer.write(null, new IIOImage(rgbImage, null, null), writeParam);
            return output.toByteArray();
        } finally {
            writer.dispose();
        }
    }

    private BufferedImage resize(BufferedImage source, int longEdgeMax) {
        int width = source.getWidth();
        int height = source.getHeight();
        int longEdge = Math.max(width, height);
        if (longEdge <= longEdgeMax) {
            return source;
        }

        double scale = (double) longEdgeMax / (double) longEdge;
        int targetWidth = Math.max(1, (int) Math.round(width * scale));
        int targetHeight = Math.max(1, (int) Math.round(height * scale));
        BufferedImage target = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D graphics = target.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        } finally {
            graphics.dispose();
        }
        return target;
    }

    private String sha256(byte[] bytes) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(bytes));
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

    private String normalizedMimeType(String mimeType) {
        return mimeType == null ? null : mimeType.trim().toLowerCase(Locale.ROOT);
    }

    private boolean isSupportedMimeType(String mimeType) {
        return "image/png".equals(mimeType) || "image/jpeg".equals(mimeType);
    }

    private ImageFormat displayFormat(String mimeType) {
        if ("image/png".equals(mimeType)) {
            return ImageFormat.PNG;
        }
        return ImageFormat.JPEG;
    }

    private float quality(int configuredQuality, int defaultQuality) {
        int quality = configuredQuality > 0 ? configuredQuality : defaultQuality;
        return Math.min(100, Math.max(1, quality)) / 100.0f;
    }

    private int[] longEdgeCandidates(int first, int... rest) {
        List<Integer> candidates = new ArrayList<>();
        addLongEdgeCandidate(candidates, first);
        for (int candidate : rest) {
            addLongEdgeCandidate(candidates, candidate);
        }
        return candidates.stream().mapToInt(Integer::intValue).toArray();
    }

    private void addLongEdgeCandidate(List<Integer> candidates, int candidate) {
        if (candidate <= 0 || candidates.contains(candidate)) {
            return;
        }
        candidates.add(candidate);
    }

    private float[] qualityCandidates(float first, float... rest) {
        List<Float> candidates = new ArrayList<>();
        addQualityCandidate(candidates, first);
        for (float candidate : rest) {
            addQualityCandidate(candidates, candidate);
        }
        float[] result = new float[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            result[i] = candidates.get(i);
        }
        return result;
    }

    private void addQualityCandidate(List<Float> candidates, float candidate) {
        float bounded = Math.min(1.0f, Math.max(0.01f, candidate));
        if (!candidates.contains(bounded)) {
            candidates.add(bounded);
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

    private enum ImageFormat {
        PNG("image/png", ".png"),
        JPEG("image/jpeg", ".jpg");

        private final String mimeType;
        private final String extension;

        ImageFormat(String mimeType, String extension) {
            this.mimeType = mimeType;
            this.extension = extension;
        }

        String mimeType() {
            return mimeType;
        }

        String extension() {
            return extension;
        }
    }

    private record EncodedImage(
        byte[] bytes,
        String mimeType,
        int width,
        int height,
        long fileSizeBytes,
        String sha256
    ) {
    }

    private static final class UUIDHolder {

        private UUIDHolder() {
        }

        static String random() {
            return java.util.UUID.randomUUID().toString();
        }
    }
}
