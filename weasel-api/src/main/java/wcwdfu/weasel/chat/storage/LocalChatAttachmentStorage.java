package wcwdfu.weasel.chat.storage;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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

    private static final Logger log = LoggerFactory.getLogger(LocalChatAttachmentStorage.class);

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
    private static final int DEFAULT_ANALYSIS_LONG_EDGE = 4096;
    private static final int DEFAULT_ANALYSIS_JPEG_QUALITY = 95;
    private static final long DEFAULT_ANALYSIS_MAX_BYTES = 8L * 1024L * 1024L;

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
    private final int analysisLongEdge;
    private final float analysisJpegQuality;
    private final long analysisMaxBytes;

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
        @Value("${app.chat.attachment-storage.preview-max-bytes:153600}") long previewMaxBytes,
        @Value("${app.chat.attachment-storage.analysis-long-edge:4096}") int analysisLongEdge,
        @Value("${app.chat.attachment-storage.analysis-jpeg-quality:95}") int analysisJpegQuality,
        @Value("${app.chat.attachment-storage.analysis-max-bytes:8388608}") long analysisMaxBytes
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
        this.analysisLongEdge = analysisLongEdge > 0 ? analysisLongEdge : DEFAULT_ANALYSIS_LONG_EDGE;
        this.analysisJpegQuality = quality(analysisJpegQuality, DEFAULT_ANALYSIS_JPEG_QUALITY);
        this.analysisMaxBytes = analysisMaxBytes > 0 ? analysisMaxBytes : DEFAULT_ANALYSIS_MAX_BYTES;
    }

    @Override
    public StoredChatAttachment storeImage(Long userId, MultipartFile file, ImageStorageOptions options) {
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
        try {
            boolean createHighQualityVariant = options != null && options.createHighQualityVariant();
            byte[] originalBytes = file.getBytes();
            if (originalBytes.length > maxImageBytes) {
                throw invalidRequest("Image file is too large.", Map.of("maxImageBytes", maxImageBytes));
            }
            int orientation = exifOrientation(originalBytes, originalMimeType);
            BufferedImage originalImage = normalizeOrientation(decode(originalBytes, originalMimeType), orientation);

            int originalWidth = originalImage.getWidth();
            int originalHeight = originalImage.getHeight();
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
            EncodedImage highQualityVariant = createHighQualityVariant
                ? analysisImage(originalBytes, originalMimeType, originalImage, orientation)
                : null;
            String analysisFilename = highQualityVariant == null ? null
                : "image/png".equals(highQualityVariant.mimeType()) ? "analysis.png" : "analysis.jpg";

            String displayStorageKey = baseStorageKey + "/display.jpg";
            String previewStorageKey = baseStorageKey + "/preview.jpg";
            String highQualityVariantStorageKey = createHighQualityVariant
                ? "analysis-images/%s/%s/%d/%s/%s".formatted(
                    now.format(DateTimeFormatter.ofPattern("yyyy")),
                    now.format(DateTimeFormatter.ofPattern("MM")),
                    userId,
                    attachmentUuid,
                    analysisFilename
                )
                : null;
            write(displayStorageKey, display.bytes());
            writtenStorageKeys.add(displayStorageKey);
            write(previewStorageKey, preview.bytes());
            writtenStorageKeys.add(previewStorageKey);
            if (highQualityVariant != null) {
                write(highQualityVariantStorageKey, highQualityVariant.bytes());
                writtenStorageKeys.add(highQualityVariantStorageKey);
            }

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
                List.copyOf(writtenStorageKeys),
                highQualityVariant == null
                    ? null
                    : new StoredImageVariant(
                        PROVIDER,
                        highQualityVariantStorageKey,
                        analysisFilename,
                        highQualityVariant.mimeType(),
                        highQualityVariant.fileSizeBytes(),
                        highQualityVariant.width(),
                        highQualityVariant.height(),
                        highQualityVariant.sha256()
                    )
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

    private BufferedImage decode(byte[] bytes, String mimeType) {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
            Iterator<ImageReader> readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) {
                throw invalidRequest("Image file could not be decoded.", Map.of("mimeType", mimeType));
            }
            ImageReader reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                String decodedMimeType = switch (format) {
                    case "jpeg", "jpg" -> "image/jpeg";
                    case "png" -> "image/png";
                    default -> null;
                };
                if (!mimeType.equals(decodedMimeType)) {
                    throw invalidRequest("Image format does not match its MIME type.", Map.of("mimeType", mimeType));
                }
                if ("image/png".equals(mimeType) && pngChunkOffset(bytes, "acTL") >= 0) {
                    throw invalidRequest("Animated image attachments are not supported.", Map.of("mimeType", mimeType));
                }
                reader.setInput(input);
                long pixelCount = Math.multiplyExact((long) reader.getWidth(0), (long) reader.getHeight(0));
                if (pixelCount > maxPixelCount) {
                    throw invalidRequest("Image dimensions are too large.",
                        Map.of("maxPixelCount", maxPixelCount, "pixelCount", pixelCount));
                }
                return reader.read(0);
            } finally {
                reader.dispose();
            }
        } catch (ChatApiException exception) {
            throw exception;
        } catch (Exception exception) {
            throw invalidRequest("Image file could not be decoded.", Map.of("mimeType", mimeType));
        }
    }

    private int pngChunkOffset(byte[] bytes, String type) {
        int offset = 8;
        while (offset + 12L <= bytes.length) {
            long length = readUnsignedInt(bytes, offset, false);
            if (offset + 12L + length > bytes.length) return -1;
            if (bytes[offset + 4] == type.charAt(0) && bytes[offset + 5] == type.charAt(1)
                && bytes[offset + 6] == type.charAt(2) && bytes[offset + 7] == type.charAt(3)) return offset;
            offset += (int) (12L + length);
        }
        return -1;
    }

    private EncodedImage analysisImage(
        byte[] originalBytes,
        String mimeType,
        BufferedImage image,
        int orientation
    ) throws Exception {
        if (orientation == 1 && Math.max(image.getWidth(), image.getHeight()) <= analysisLongEdge
            && originalBytes.length <= analysisMaxBytes) {
            return new EncodedImage(originalBytes, mimeType, image.getWidth(), image.getHeight(),
                originalBytes.length, sha256(originalBytes));
        }
        int[] longEdges = Arrays.stream(longEdgeCandidates(analysisLongEdge, 3072, 2560, 2048))
            .filter(longEdge -> longEdge <= analysisLongEdge).toArray();
        return encodeJpegWithinMaxBytes(image, longEdges,
            qualityCandidates(analysisJpegQuality, 0.92f, 0.90f), analysisMaxBytes, "analysis");
    }

    private BufferedImage normalizeOrientation(BufferedImage source, int orientation) {
        if (orientation <= 1 || orientation > 8) {
            return source;
        }
        int sourceWidth = source.getWidth();
        int sourceHeight = source.getHeight();
        boolean swapDimensions = orientation >= 5;
        int targetWidth = swapDimensions ? sourceHeight : sourceWidth;
        int targetHeight = swapDimensions ? sourceWidth : sourceHeight;
        BufferedImage target = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB);

        for (int y = 0; y < sourceHeight; y++) {
            for (int x = 0; x < sourceWidth; x++) {
                int targetX;
                int targetY;
                switch (orientation) {
                    case 2 -> {
                        targetX = sourceWidth - 1 - x;
                        targetY = y;
                    }
                    case 3 -> {
                        targetX = sourceWidth - 1 - x;
                        targetY = sourceHeight - 1 - y;
                    }
                    case 4 -> {
                        targetX = x;
                        targetY = sourceHeight - 1 - y;
                    }
                    case 5 -> {
                        targetX = y;
                        targetY = x;
                    }
                    case 6 -> {
                        targetX = sourceHeight - 1 - y;
                        targetY = x;
                    }
                    case 7 -> {
                        targetX = sourceHeight - 1 - y;
                        targetY = sourceWidth - 1 - x;
                    }
                    case 8 -> {
                        targetX = y;
                        targetY = sourceWidth - 1 - x;
                    }
                    default -> throw new IllegalArgumentException("Unsupported EXIF orientation: " + orientation);
                }
                target.setRGB(targetX, targetY, source.getRGB(x, y));
            }
        }
        return target;
    }

    private int exifOrientation(byte[] bytes, String mimeType) {
        if ("image/png".equals(mimeType)) {
            int offset = pngChunkOffset(bytes, "eXIf");
            return offset < 0 ? 1 : tiffOrientation(bytes, offset + 8, (int) readUnsignedInt(bytes, offset, false));
        }
        if (!"image/jpeg".equals(mimeType) || bytes.length < 4) {
            return 1;
        }
        if (unsignedByte(bytes, 0) != 0xFF || unsignedByte(bytes, 1) != 0xD8) {
            return 1;
        }

        int offset = 2;
        while (offset + 4 <= bytes.length) {
            if (unsignedByte(bytes, offset) != 0xFF) {
                return 1;
            }
            while (offset < bytes.length && unsignedByte(bytes, offset) == 0xFF) {
                offset++;
            }
            if (offset >= bytes.length) {
                return 1;
            }
            int marker = unsignedByte(bytes, offset++);
            if (marker == 0xDA || marker == 0xD9) {
                return 1;
            }
            if (marker >= 0xD0 && marker <= 0xD7) {
                continue;
            }
            if (offset + 2 > bytes.length) {
                return 1;
            }

            int segmentLength = readUnsignedShort(bytes, offset, false);
            offset += 2;
            if (segmentLength < 2) {
                return 1;
            }
            int segmentStart = offset;
            int segmentDataLength = segmentLength - 2;
            if (segmentStart + segmentDataLength > bytes.length) {
                return 1;
            }
            if (marker == 0xE1 && hasExifHeader(bytes, segmentStart, segmentDataLength)) {
                return tiffOrientation(bytes, segmentStart + 6, segmentDataLength - 6);
            }
            offset = segmentStart + segmentDataLength;
        }
        return 1;
    }

    private boolean hasExifHeader(byte[] bytes, int offset, int length) {
        return length >= 14
            && bytes[offset] == 'E'
            && bytes[offset + 1] == 'x'
            && bytes[offset + 2] == 'i'
            && bytes[offset + 3] == 'f'
            && bytes[offset + 4] == 0
            && bytes[offset + 5] == 0;
    }

    private int tiffOrientation(byte[] bytes, int tiffStart, int tiffLength) {
        if (tiffLength < 14 || tiffStart + tiffLength > bytes.length) {
            return 1;
        }

        boolean littleEndian;
        if (bytes[tiffStart] == 'I' && bytes[tiffStart + 1] == 'I') {
            littleEndian = true;
        } else if (bytes[tiffStart] == 'M' && bytes[tiffStart + 1] == 'M') {
            littleEndian = false;
        } else {
            return 1;
        }
        if (readUnsignedShort(bytes, tiffStart + 2, littleEndian) != 42) {
            return 1;
        }

        long firstIfdOffset = readUnsignedInt(bytes, tiffStart + 4, littleEndian);
        if (firstIfdOffset < 8 || firstIfdOffset > tiffLength - 2L) {
            return 1;
        }
        int ifdStart = tiffStart + (int) firstIfdOffset;
        int entryCount = readUnsignedShort(bytes, ifdStart, littleEndian);
        int entriesStart = ifdStart + 2;
        for (int entryIndex = 0; entryIndex < entryCount; entryIndex++) {
            int entryOffset = entriesStart + entryIndex * 12;
            if (entryOffset + 12 > tiffStart + tiffLength) {
                return 1;
            }
            int tag = readUnsignedShort(bytes, entryOffset, littleEndian);
            int type = readUnsignedShort(bytes, entryOffset + 2, littleEndian);
            long count = readUnsignedInt(bytes, entryOffset + 4, littleEndian);
            if (tag == 0x0112 && type == 3 && count >= 1) {
                int orientation = readUnsignedShort(bytes, entryOffset + 8, littleEndian);
                return orientation >= 1 && orientation <= 8 ? orientation : 1;
            }
        }
        return 1;
    }

    private int unsignedByte(byte[] bytes, int offset) {
        return bytes[offset] & 0xFF;
    }

    private int readUnsignedShort(byte[] bytes, int offset, boolean littleEndian) {
        if (littleEndian) {
            return unsignedByte(bytes, offset) | (unsignedByte(bytes, offset + 1) << 8);
        }
        return (unsignedByte(bytes, offset) << 8) | unsignedByte(bytes, offset + 1);
    }

    private long readUnsignedInt(byte[] bytes, int offset, boolean littleEndian) {
        long first = readUnsignedShort(bytes, offset, littleEndian);
        long second = readUnsignedShort(bytes, offset + 2, littleEndian);
        if (littleEndian) {
            return first | (second << 16);
        }
        return (first << 16) | second;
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
            log.warn(
                "Skipped chat attachment deletion because the storage provider is unsupported. "
                    + "storageProvider={}, storageKey={}",
                storageProvider,
                storageKey
            );
            return;
        }
        try {
            Files.deleteIfExists(resolveStorageKey(storageKey));
        } catch (Exception exception) {
            log.warn(
                "Failed to delete chat attachment file. storageProvider={}, storageKey={}",
                storageProvider,
                storageKey,
                exception
            );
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
                EncodedImage encoded = encodeJpeg(resized, jpegQuality);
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

    private EncodedImage encodeJpeg(BufferedImage image, float jpegQuality) throws Exception {
        byte[] bytes = writeJpeg(image, jpegQuality);
        return new EncodedImage(
            bytes,
            "image/jpeg",
            image.getWidth(),
            image.getHeight(),
            bytes.length,
            sha256(bytes)
        );
    }

    private EncodedImage encodeJpegWithinMaxBytes(
        BufferedImage source,
        int[] longEdgeCandidates,
        float[] qualityCandidates,
        long maxBytes,
        String variant
    ) throws Exception {
        EncodedImage smallest = null;
        for (int longEdge : longEdgeCandidates) {
            BufferedImage resized = resize(source, longEdge);
            for (float jpegQuality : qualityCandidates) {
                EncodedImage encoded = encodeJpeg(resized, jpegQuality);
                if (smallest == null || encoded.fileSizeBytes() < smallest.fileSizeBytes()) {
                    smallest = encoded;
                }
                if (encoded.fileSizeBytes() <= maxBytes) {
                    return encoded;
                }
            }
        }
        long smallestBytes = smallest == null ? 0 : smallest.fileSizeBytes();
        throw invalidRequest(
            "Processed image variant is too large.",
            Map.of("variant", variant, "maxBytes", maxBytes, "fileSizeBytes", smallestBytes)
        );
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
