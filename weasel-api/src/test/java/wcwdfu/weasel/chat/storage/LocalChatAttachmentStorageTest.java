package wcwdfu.weasel.chat.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mock.web.MockMultipartFile;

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

        storage.delete(stored.highQualityVariant().storageProvider(), stored.highQualityVariant().storageKey());

        assertThat(Files.exists(tempDir.resolve(stored.highQualityVariant().storageKey()))).isFalse();
    }

    @Test
    void storeImageShouldSkipAnalysisImageWhenNotRequested() throws Exception {
        LocalChatAttachmentStorage storage = storage();
        MockMultipartFile image = image();

        StoredChatAttachment stored = storage.storeImage(1L, image, ImageStorageOptions.standard());

        assertThat(stored.highQualityVariant()).isNull();
        assertThat(stored.storageKeys()).noneMatch(storageKey -> storageKey.startsWith("analysis-images/"));
    }

    @Test
    void storeImageShouldNormalizeJpegExifOrientation() throws Exception {
        LocalChatAttachmentStorage storage = storage();
        MockMultipartFile image = new MockMultipartFile(
            "file",
            "rotated.jpg",
            "image/jpeg",
            withExifOrientation(jpegBytes(20, 10), 6)
        );

        StoredChatAttachment stored = storage.storeImage(1L, image, ImageStorageOptions.withHighQualityVariant());

        assertThat(stored.width()).isEqualTo(10);
        assertThat(stored.height()).isEqualTo(20);
        assertThat(stored.highQualityVariant().width()).isEqualTo(10);
        assertThat(stored.highQualityVariant().height()).isEqualTo(20);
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
            4096,
            95,
            8L * 1024L * 1024L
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
