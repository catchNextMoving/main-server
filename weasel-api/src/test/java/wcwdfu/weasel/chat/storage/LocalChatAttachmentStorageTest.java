package wcwdfu.weasel.chat.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Arrays;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockMultipartFile;
import wcwdfu.weasel.chat.service.ChatApiException;

@ExtendWith(OutputCaptureExtension.class)
class LocalChatAttachmentStorageTest {

    @TempDir
    Path tempDir;

    @Test
    void storeImageShouldCreateTemporaryAnalysisImageWhenRequested() throws Exception {
        LocalChatAttachmentStorage storage = storage();
        MockMultipartFile image = image();

        StoredChatAttachment stored = storage.storeImage(1L, image, ImageStorageOptions.withHighQualityVariant());

        assertThat(stored.originalFilename()).isEqualTo("chart.png");
        assertThat(stored.highQualityVariant()).isNotNull();
        assertThat(stored.highQualityVariant().storageKey()).startsWith("analysis-images/");
        assertThat(Files.exists(tempDir.resolve(stored.highQualityVariant().storageKey()))).isTrue();
        assertThat(stored.storageKeys()).contains(stored.highQualityVariant().storageKey());
        assertThat(stored.highQualityVariant().filename()).isEqualTo("analysis.png");
        assertThat(stored.highQualityVariant().mimeType()).isEqualTo("image/png");
        assertThat(Files.readAllBytes(tempDir.resolve(stored.highQualityVariant().storageKey())))
            .isEqualTo(image.getBytes());
        assertThat(stored.highQualityVariant().fileSizeBytes()).isEqualTo(image.getSize());
        assertThat(stored.highQualityVariant().sha256()).isEqualTo(
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(image.getBytes())));
        assertThat(stored.mimeType()).isEqualTo("image/jpeg");
        assertThat(stored.storageKey()).endsWith("/display.jpg");

        storage.delete(stored.highQualityVariant().storageProvider(), stored.highQualityVariant().storageKey());

        assertThat(Files.exists(tempDir.resolve(stored.highQualityVariant().storageKey()))).isFalse();
    }

    @Test
    void storeImageShouldPreserveJpegBytesAndMetadataAtAnalysisLimits() throws Exception {
        byte[] bytes = withExifOrientation(jpegBytes(20, 10), 1);
        LocalChatAttachmentStorage storage = storage(20, bytes.length);

        StoredChatAttachment stored = storage.storeImage(1L,
            new MockMultipartFile("file", "upload.png", "image/jpeg", bytes),
            ImageStorageOptions.withHighQualityVariant());

        assertThat(stored.highQualityVariant().filename()).isEqualTo("analysis.jpg");
        assertThat(stored.highQualityVariant().mimeType()).isEqualTo("image/jpeg");
        assertThat(stored.highQualityVariant().width()).isEqualTo(20);
        assertThat(stored.highQualityVariant().height()).isEqualTo(10);
        assertThat(Files.readAllBytes(tempDir.resolve(stored.highQualityVariant().storageKey()))).isEqualTo(bytes);
    }

    @Test
    void storeImageShouldPreserveTransparentPng() throws Exception {
        BufferedImage image = new BufferedImage(20, 10, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(5, 5, 0x807F3210);
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        byte[] bytes = output.toByteArray();

        StoredChatAttachment stored = storage().storeImage(1L,
            new MockMultipartFile("file", "chart.png", "image/png", bytes),
            ImageStorageOptions.withHighQualityVariant());

        assertThat(Files.readAllBytes(tempDir.resolve(stored.highQualityVariant().storageKey()))).isEqualTo(bytes);
        assertThat(stored.highQualityVariant().mimeType()).isEqualTo("image/png");
    }

    @Test
    void storeImageShouldResizeOnlyAnalysisWhenItsLongEdgeLimitIsExceeded() throws Exception {
        StoredChatAttachment stored = storage(320, 8388608).storeImage(1L, image(),
            ImageStorageOptions.withHighQualityVariant());

        assertThat(stored.width()).isEqualTo(640);
        assertThat(stored.highQualityVariant().width()).isEqualTo(320);
        assertThat(stored.highQualityVariant().height()).isEqualTo(180);
        assertThat(stored.highQualityVariant().mimeType()).isEqualTo("image/jpeg");
        assertThat(stored.highQualityVariant().filename()).isEqualTo("analysis.jpg");
    }

    @Test
    void storeImageShouldEncodeWhenOriginalExceedsAnalysisByteBudget() throws Exception {
        byte[] original = jpegBytes(20, 10);
        byte[] padded = Arrays.copyOf(original, original.length + 10000);

        StoredChatAttachment stored = storage(4096, 2000).storeImage(1L,
            new MockMultipartFile("file", "chart.jpg", "image/jpeg", padded),
            ImageStorageOptions.withHighQualityVariant());

        assertThat(stored.highQualityVariant().fileSizeBytes()).isLessThanOrEqualTo(2000);
        assertThat(stored.highQualityVariant().width()).isEqualTo(20);
        assertThat(Files.readAllBytes(tempDir.resolve(stored.highQualityVariant().storageKey()))).isNotEqualTo(padded);
    }

    @Test
    void storeImageShouldRejectUnachievableAnalysisBudgetWithoutWritingFiles() throws Exception {
        assertThatThrownBy(() -> storage(320, 1).storeImage(1L, image(), ImageStorageOptions.withHighQualityVariant()))
            .isInstanceOf(ChatApiException.class).hasMessage("Processed image variant is too large.");
        try (var files = Files.walk(tempDir)) {
            assertThat(files.filter(Files::isRegularFile)).isEmpty();
        }
    }

    @Test
    void storeImageShouldRejectMismatchedAndUnsupportedEncodedFormats() throws Exception {
        assertThatThrownBy(() -> storage().storeImage(1L,
            new MockMultipartFile("file", "chart.jpg", "image/jpeg", pngBytes()),
            ImageStorageOptions.withHighQualityVariant()))
            .isInstanceOf(ChatApiException.class).hasMessage("Image format does not match its MIME type.");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(20, 10, BufferedImage.TYPE_INT_RGB), "gif", output);
        assertThatThrownBy(() -> storage().storeImage(1L,
            new MockMultipartFile("file", "chart.png", "image/png", output.toByteArray()),
            ImageStorageOptions.withHighQualityVariant()))
            .isInstanceOf(ChatApiException.class).hasMessage("Image format does not match its MIME type.");
    }

    @Test
    void storeImageShouldRejectUndecodableImage() {
        assertThatThrownBy(() -> storage().storeImage(1L,
            new MockMultipartFile("file", "chart.png", "image/png", new byte[] {1, 2, 3}),
            ImageStorageOptions.withHighQualityVariant()))
            .isInstanceOf(ChatApiException.class).hasMessage("Image file could not be decoded.");
    }

    @Test
    void storeImageShouldCheckPixelAndUploadLimitsBeforeWriting() throws Exception {
        LocalChatAttachmentStorage storage = storage();
        ReflectionTestUtils.setField(storage, "maxPixelCount", 100L);
        assertThatThrownBy(() -> storage.storeImage(1L, image(), ImageStorageOptions.withHighQualityVariant()))
            .isInstanceOf(ChatApiException.class).hasMessage("Image dimensions are too large.");
        ReflectionTestUtils.setField(storage, "maxImageBytes", 1L);
        assertThatThrownBy(() -> storage.storeImage(1L, image(), ImageStorageOptions.withHighQualityVariant()))
            .isInstanceOf(ChatApiException.class).hasMessage("Image file is too large.");
        try (var files = Files.walk(tempDir)) {
            assertThat(files.filter(Files::isRegularFile)).isEmpty();
        }
    }

    @Test
    void storeImageShouldCleanDisplayAndPreviewIfAnalysisWriteFails() throws Exception {
        Files.writeString(tempDir.resolve("analysis-images"), "block analysis directory creation");
        assertThatThrownBy(() -> storage().storeImage(1L, image(), ImageStorageOptions.withHighQualityVariant()))
            .isInstanceOf(ChatApiException.class).hasMessage("Failed to store chat attachment.");
        try (var files = Files.walk(tempDir.resolve("chat-attachments"))) {
            assertThat(files.filter(Files::isRegularFile)).isEmpty();
        }
    }

    @Test
    void storeImageShouldRejectAnimatedPng() throws Exception {
        byte[] animationControl = new byte[8];
        writeInt(animationControl, 0, 1);

        assertThatThrownBy(() -> storage().storeImage(1L,
            new MockMultipartFile("file", "chart.png", "image/png", withPngChunk(pngBytes(), "acTL", animationControl)),
            ImageStorageOptions.withHighQualityVariant()))
            .isInstanceOf(ChatApiException.class).hasMessage("Animated image attachments are not supported.");
    }

    @Test
    void storeImageShouldNormalizePngExifOrientation() throws Exception {
        byte[] tiff = Arrays.copyOfRange(withExifOrientation(jpegBytes(20, 10), 6), 12, 38);
        byte[] bytes = withPngChunk(pngBytes(), "eXIf", tiff);
        StoredChatAttachment stored = storage().storeImage(1L,
            new MockMultipartFile("file", "chart.png", "image/png", bytes), ImageStorageOptions.withHighQualityVariant());

        assertThat(stored.highQualityVariant().mimeType()).isEqualTo("image/jpeg");
        assertThat(stored.highQualityVariant().width()).isEqualTo(360);
        assertThat(stored.highQualityVariant().height()).isEqualTo(640);
        assertThat(Files.readAllBytes(tempDir.resolve(stored.highQualityVariant().storageKey()))).isNotEqualTo(bytes);
    }

    @Test
    void storeImageShouldSkipAnalysisImageWhenNotRequested() throws Exception {
        LocalChatAttachmentStorage storage = storage();
        MockMultipartFile image = image();

        StoredChatAttachment stored = storage.storeImage(1L, image, ImageStorageOptions.standard());

        assertThat(stored.highQualityVariant()).isNull();
        assertThat(stored.storageKeys()).noneMatch(storageKey -> storageKey.startsWith("analysis-images/"));
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 3, 4, 5, 6, 7, 8})
    void storeImageShouldNormalizeJpegExifOrientation(int orientation) throws Exception {
        LocalChatAttachmentStorage storage = storage();
        MockMultipartFile image = new MockMultipartFile(
            "file",
            "rotated.jpg",
            "image/jpeg",
            withExifOrientation(jpegBytes(20, 10), orientation)
        );

        StoredChatAttachment stored = storage.storeImage(1L, image, ImageStorageOptions.withHighQualityVariant());

        assertThat(stored.width()).isEqualTo(orientation >= 5 ? 10 : 20);
        assertThat(stored.height()).isEqualTo(orientation >= 5 ? 20 : 10);
        assertThat(stored.highQualityVariant().width()).isEqualTo(stored.width());
        assertThat(stored.highQualityVariant().height()).isEqualTo(stored.height());
        assertThat(Files.readAllBytes(tempDir.resolve(stored.highQualityVariant().storageKey())))
            .isNotEqualTo(image.getBytes());
    }

    @Test
    void deleteFailureShouldLogAWarning(CapturedOutput output) throws Exception {
        LocalChatAttachmentStorage storage = storage();
        String storageKey = "chat-attachments/non-empty-directory";
        Path nonEmptyDirectory = tempDir.resolve(storageKey);
        Files.createDirectories(nonEmptyDirectory);
        Files.writeString(nonEmptyDirectory.resolve("remaining-file.txt"), "still present");

        storage.delete("LOCAL", storageKey);

        assertThat(output.getOut())
            .contains("WARN")
            .contains("Failed to delete chat attachment file")
            .contains("storageKey=" + storageKey);
        assertThat(nonEmptyDirectory).exists();
    }

    private LocalChatAttachmentStorage storage() {
        return storage(4096, 8L * 1024L * 1024L);
    }

    private LocalChatAttachmentStorage storage(int analysisLongEdge, long analysisMaxBytes) {
        return new LocalChatAttachmentStorage(
            tempDir.toString(),
            8L * 1024L * 1024L,
            16_000_000L,
            1920,
            86,
            512000,
            716800,
            512,
            76,
            102400,
            153600,
            analysisLongEdge,
            95,
            analysisMaxBytes
        );
    }

    private MockMultipartFile image() throws Exception {
        return new MockMultipartFile(
            "file",
            "chart.png",
            "image/png",
            pngBytes()
        );
    }

    private byte[] pngBytes() throws Exception {
        BufferedImage image = new BufferedImage(640, 360, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
            graphics.setColor(Color.BLACK);
            graphics.drawLine(40, 300, 600, 80);
            graphics.drawLine(40, 300, 40, 40);
            graphics.drawLine(40, 300, 620, 300);
        } finally {
            graphics.dispose();
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            ImageIO.write(image, "png", output);
            return output.toByteArray();
        }
    }

    private byte[] jpegBytes(int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        try {
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight());
            graphics.setColor(Color.BLACK);
            graphics.drawLine(0, 0, image.getWidth() - 1, 0);
            graphics.drawLine(0, 0, 0, image.getHeight() - 1);
        } finally {
            graphics.dispose();
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            ImageIO.write(image, "jpg", output);
            return output.toByteArray();
        }
    }

    private byte[] withExifOrientation(byte[] jpegBytes, int orientation) throws Exception {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            output.write(jpegBytes, 0, 2);
            output.write(exifOrientationSegment(orientation));
            output.write(jpegBytes, 2, jpegBytes.length - 2);
            return output.toByteArray();
        }
    }

    private byte[] exifOrientationSegment(int orientation) throws Exception {
        byte[] tiff = new byte[26];
        tiff[0] = 'M';
        tiff[1] = 'M';
        writeShort(tiff, 2, 42);
        writeInt(tiff, 4, 8);
        writeShort(tiff, 8, 1);
        writeShort(tiff, 10, 0x0112);
        writeShort(tiff, 12, 3);
        writeInt(tiff, 14, 1);
        writeShort(tiff, 18, orientation);
        writeShort(tiff, 20, 0);
        writeInt(tiff, 22, 0);

        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            int payloadLength = 6 + tiff.length;
            output.write(0xFF);
            output.write(0xE1);
            writeShort(output, payloadLength + 2);
            output.write(new byte[] {'E', 'x', 'i', 'f', 0, 0});
            output.write(tiff);
            return output.toByteArray();
        }
    }

    private void writeShort(byte[] bytes, int offset, int value) {
        bytes[offset] = (byte) ((value >>> 8) & 0xFF);
        bytes[offset + 1] = (byte) (value & 0xFF);
    }

    private byte[] withPngChunk(byte[] png, String type, byte[] data) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        output.write(png, 0, 33);
        byte[] chunk = new byte[data.length + 12];
        writeInt(chunk, 0, data.length);
        for (int i = 0; i < 4; i++) chunk[i + 4] = (byte) type.charAt(i);
        System.arraycopy(data, 0, chunk, 8, data.length);
        var crc = new CRC32();
        crc.update(chunk, 4, data.length + 4);
        writeInt(chunk, data.length + 8, (int) crc.getValue());
        output.write(chunk);
        output.write(png, 33, png.length - 33);
        return output.toByteArray();
    }

    private void writeInt(byte[] bytes, int offset, int value) {
        bytes[offset] = (byte) ((value >>> 24) & 0xFF);
        bytes[offset + 1] = (byte) ((value >>> 16) & 0xFF);
        bytes[offset + 2] = (byte) ((value >>> 8) & 0xFF);
        bytes[offset + 3] = (byte) (value & 0xFF);
    }

    private void writeShort(ByteArrayOutputStream output, int value) {
        output.write((value >>> 8) & 0xFF);
        output.write(value & 0xFF);
    }
}
