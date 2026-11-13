package wcwdfu.weasel.chat.storage

import java.util.HexFormat
import java.util.Arrays

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.chat.service.ChatApiException
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.*
import java.util.function.Predicate
import java.util.zip.CRC32
import javax.imageio.ImageIO

@ExtendWith(OutputCaptureExtension::class)
class LocalChatAttachmentStorageTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun missingImageKeepsTheBadRequestContract() {
        Assertions.assertThatThrownBy { storage().storeImage(1L, null, ImageStorageOptions.withHighQualityVariant()) }
            .isInstanceOfSatisfying(ChatApiException::class.java) {
                Assertions.assertThat(it.status.value()).isEqualTo(400)
                Assertions.assertThat(it.code).isEqualTo("CHAT_INVALID_REQUEST")
            }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun storeImageShouldCreateTemporaryAnalysisImageWhenRequested() {
        val storage = storage()
        val image = image()

        val stored = storage.storeImage(1L, image, ImageStorageOptions.withHighQualityVariant())

        Assertions.assertThat(stored.originalFilename).isEqualTo("chart.png")
        Assertions.assertThat<StoredImageVariant?>(stored.highQualityVariant).isNotNull()
        Assertions.assertThat(stored.highQualityVariant!!.storageKey).startsWith("analysis-images/")
        Assertions.assertThat(Files.exists(tempDir.resolve(stored.highQualityVariant.storageKey))).isTrue()
        Assertions.assertThat<String?>(stored.storageKeys).contains(stored.highQualityVariant.storageKey)
        Assertions.assertThat(stored.highQualityVariant.filename).isEqualTo("analysis.png")
        Assertions.assertThat(stored.highQualityVariant.mimeType).isEqualTo("image/png")
        Assertions.assertThat(Files.readAllBytes(tempDir.resolve(stored.highQualityVariant.storageKey)))
            .isEqualTo(image.getBytes())
        Assertions.assertThat(stored.highQualityVariant.fileSizeBytes).isEqualTo(image.getSize())
        Assertions.assertThat(stored.highQualityVariant.sha256).isEqualTo(
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(image.getBytes()))
        )
        Assertions.assertThat(stored.mimeType).isEqualTo("image/jpeg")
        Assertions.assertThat(stored.storageKey).endsWith("/display.jpg")

        storage.delete(stored.highQualityVariant.storageProvider, stored.highQualityVariant.storageKey!!)

        Assertions.assertThat(Files.exists(tempDir.resolve(stored.highQualityVariant.storageKey))).isFalse()
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun storeImageShouldPreserveJpegBytesAndMetadataAtAnalysisLimits() {
        val bytes = withExifOrientation(jpegBytes(20, 10), 1)
        val storage = storage(20, bytes.size.toLong())

        val stored = storage.storeImage(
            1L,
            MockMultipartFile("file", "upload.png", "image/jpeg", bytes),
            ImageStorageOptions.withHighQualityVariant()
        )

        Assertions.assertThat(stored.highQualityVariant!!.filename).isEqualTo("analysis.jpg")
        Assertions.assertThat(stored.highQualityVariant.mimeType).isEqualTo("image/jpeg")
        Assertions.assertThat(stored.highQualityVariant.width).isEqualTo(20)
        Assertions.assertThat(stored.highQualityVariant.height).isEqualTo(10)
        Assertions.assertThat(Files.readAllBytes(tempDir.resolve(stored.highQualityVariant.storageKey)))
            .isEqualTo(bytes)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun storeImageShouldPreserveTransparentPng() {
        val image = BufferedImage(20, 10, BufferedImage.TYPE_INT_ARGB)
        image.setRGB(5, 5, -0x7f80cdf0)
        val output = ByteArrayOutputStream()
        ImageIO.write(image, "png", output)
        val bytes = output.toByteArray()

        val stored = storage().storeImage(
            1L,
            MockMultipartFile("file", "chart.png", "image/png", bytes),
            ImageStorageOptions.withHighQualityVariant()
        )

        Assertions.assertThat(Files.readAllBytes(tempDir.resolve(stored.highQualityVariant!!.storageKey)))
            .isEqualTo(bytes)
        Assertions.assertThat(stored.highQualityVariant.mimeType).isEqualTo("image/png")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun storeImageShouldResizeOnlyAnalysisWhenItsLongEdgeLimitIsExceeded() {
        val stored = storage(320, 8388608).storeImage(
            1L, image(),
            ImageStorageOptions.withHighQualityVariant()
        )

        Assertions.assertThat(stored.width).isEqualTo(640)
        Assertions.assertThat(stored.highQualityVariant!!.width).isEqualTo(320)
        Assertions.assertThat(stored.highQualityVariant.height).isEqualTo(180)
        Assertions.assertThat(stored.highQualityVariant.mimeType).isEqualTo("image/jpeg")
        Assertions.assertThat(stored.highQualityVariant.filename).isEqualTo("analysis.jpg")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun storeImageShouldEncodeWhenOriginalExceedsAnalysisByteBudget() {
        val original = jpegBytes(20, 10)
        val padded: ByteArray = original.copyOf(original.size + 10000)

        val stored = storage(4096, 2000).storeImage(
            1L,
            MockMultipartFile("file", "chart.jpg", "image/jpeg", padded),
            ImageStorageOptions.withHighQualityVariant()
        )

        Assertions.assertThat(stored.highQualityVariant!!.fileSizeBytes).isLessThanOrEqualTo(2000)
        Assertions.assertThat(stored.highQualityVariant.width).isEqualTo(20)
        Assertions.assertThat(Files.readAllBytes(tempDir.resolve(stored.highQualityVariant.storageKey)))
            .isNotEqualTo(padded)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun storeImageShouldRejectUnachievableAnalysisBudgetWithoutWritingFiles() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            storage(320, 1).storeImage(
                1L,
                image(),
                ImageStorageOptions.withHighQualityVariant()
            )
        })
            .isInstanceOf(ChatApiException::class.java).hasMessage("Processed image variant is too large.")
        Files.walk(tempDir).use { files ->
            Assertions.assertThat<Path?>(files.filter { path: Path -> Files.isRegularFile(path) }).isEmpty()
        }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun storeImageShouldRejectMismatchedAndUnsupportedEncodedFormats() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            storage().storeImage(
                1L,
                MockMultipartFile("file", "chart.jpg", "image/jpeg", pngBytes()),
                ImageStorageOptions.withHighQualityVariant()
            )
        })
            .isInstanceOf(ChatApiException::class.java).hasMessage("Image format does not match its MIME type.")
        val output = ByteArrayOutputStream()
        ImageIO.write(BufferedImage(20, 10, BufferedImage.TYPE_INT_RGB), "gif", output)
        Assertions.assertThatThrownBy(ThrowingCallable {
            storage().storeImage(
                1L,
                MockMultipartFile("file", "chart.png", "image/png", output.toByteArray()),
                ImageStorageOptions.withHighQualityVariant()
            )
        })
            .isInstanceOf(ChatApiException::class.java).hasMessage("Image format does not match its MIME type.")
    }

    @Test
    fun storeImageShouldRejectUndecodableImage() {
        Assertions.assertThatThrownBy(ThrowingCallable {
            storage().storeImage(
                1L,
                MockMultipartFile("file", "chart.png", "image/png", byteArrayOf(1, 2, 3)),
                ImageStorageOptions.withHighQualityVariant()
            )
        })
            .isInstanceOf(ChatApiException::class.java).hasMessage("Image file could not be decoded.")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun storeImageShouldCheckPixelAndUploadLimitsBeforeWriting() {
        val storage = storage()
        ReflectionTestUtils.setField(storage, "maxPixelCount", 100L)
        Assertions.assertThatThrownBy(ThrowingCallable {
            storage.storeImage(
                1L,
                image(),
                ImageStorageOptions.withHighQualityVariant()
            )
        })
            .isInstanceOf(ChatApiException::class.java).hasMessage("Image dimensions are too large.")
        ReflectionTestUtils.setField(storage, "maxImageBytes", 1L)
        Assertions.assertThatThrownBy(ThrowingCallable {
            storage.storeImage(
                1L,
                image(),
                ImageStorageOptions.withHighQualityVariant()
            )
        })
            .isInstanceOf(ChatApiException::class.java).hasMessage("Image file is too large.")
        Files.walk(tempDir).use { files ->
            Assertions.assertThat<Path?>(files.filter { path: Path -> Files.isRegularFile(path) }).isEmpty()
        }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun storeImageShouldCleanDisplayAndPreviewIfAnalysisWriteFails() {
        Files.writeString(tempDir.resolve("analysis-images"), "block analysis directory creation")
        Assertions.assertThatThrownBy(ThrowingCallable {
            storage().storeImage(
                1L,
                image(),
                ImageStorageOptions.withHighQualityVariant()
            )
        })
            .isInstanceOf(ChatApiException::class.java).hasMessage("Failed to store chat attachment.")
        Files.walk(tempDir.resolve("chat-attachments")).use { files ->
            Assertions.assertThat<Path?>(files.filter { path: Path -> Files.isRegularFile(path) }).isEmpty()
        }
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun storeImageShouldRejectAnimatedPng() {
        val animationControl = ByteArray(8)
        writeInt(animationControl, 0, 1)

        Assertions.assertThatThrownBy(ThrowingCallable {
            storage().storeImage(
                1L,
                MockMultipartFile("file", "chart.png", "image/png", withPngChunk(pngBytes(), "acTL", animationControl)),
                ImageStorageOptions.withHighQualityVariant()
            )
        })
            .isInstanceOf(ChatApiException::class.java).hasMessage("Animated image attachments are not supported.")
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun storeImageShouldNormalizePngExifOrientation() {
        val tiff = Arrays.copyOfRange(withExifOrientation(jpegBytes(20, 10), 6), 12, 38)
        val bytes = withPngChunk(pngBytes(), "eXIf", tiff)
        val stored = storage().storeImage(
            1L,
            MockMultipartFile("file", "chart.png", "image/png", bytes), ImageStorageOptions.withHighQualityVariant()
        )

        Assertions.assertThat(stored.highQualityVariant!!.mimeType).isEqualTo("image/jpeg")
        Assertions.assertThat(stored.highQualityVariant.width).isEqualTo(360)
        Assertions.assertThat(stored.highQualityVariant.height).isEqualTo(640)
        Assertions.assertThat(Files.readAllBytes(tempDir.resolve(stored.highQualityVariant.storageKey)))
            .isNotEqualTo(bytes)
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun storeImageShouldSkipAnalysisImageWhenNotRequested() {
        val storage = storage()
        val image = image()

        val stored = storage.storeImage(1L, image, ImageStorageOptions.standard())

        Assertions.assertThat<StoredImageVariant?>(stored.highQualityVariant).isNull()
        Assertions.assertThat<String?>(stored.storageKeys)
            .noneMatch(Predicate { storageKey: String -> storageKey.startsWith("analysis-images/") })
    }

    @ParameterizedTest
    @ValueSource(ints = [2, 3, 4, 5, 6, 7, 8])
    @kotlin.Throws(Exception::class)
    fun storeImageShouldNormalizeJpegExifOrientation(orientation: Int) {
        val storage = storage()
        val image = MockMultipartFile(
            "file",
            "rotated.jpg",
            "image/jpeg",
            withExifOrientation(jpegBytes(20, 10), orientation)
        )

        val stored = storage.storeImage(1L, image, ImageStorageOptions.withHighQualityVariant())

        Assertions.assertThat(stored.width).isEqualTo(if (orientation >= 5) 10 else 20)
        Assertions.assertThat(stored.height).isEqualTo(if (orientation >= 5) 20 else 10)
        Assertions.assertThat(stored.highQualityVariant!!.width).isEqualTo(stored.width)
        Assertions.assertThat(stored.highQualityVariant.height).isEqualTo(stored.height)
        Assertions.assertThat(Files.readAllBytes(tempDir.resolve(stored.highQualityVariant.storageKey)))
            .isNotEqualTo(image.getBytes())
    }

    @Test
    @kotlin.Throws(Exception::class)
    fun deleteFailureShouldLogAWarning(output: CapturedOutput) {
        val storage = storage()
        val storageKey = "chat-attachments/non-empty-directory"
        val nonEmptyDirectory = tempDir.resolve(storageKey)
        Files.createDirectories(nonEmptyDirectory)
        Files.writeString(nonEmptyDirectory.resolve("remaining-file.txt"), "still present")

        storage.delete("LOCAL", storageKey)

        Assertions.assertThat(output.getOut())
            .contains("WARN")
            .contains("Failed to delete chat attachment file")
            .contains("storageKey=" + storageKey)
        Assertions.assertThat(nonEmptyDirectory).exists()
    }

    private fun storage(
        analysisLongEdge: Int = 4096,
        analysisMaxBytes: Long = 8L * 1024L * 1024L
    ): LocalChatAttachmentStorage {
        return LocalChatAttachmentStorage(
            tempDir.toString(),
            8L * 1024L * 1024L,
            16000000L,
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
        )
    }

    @kotlin.Throws(Exception::class)
    private fun image(): MockMultipartFile {
        return MockMultipartFile(
            "file",
            "chart.png",
            "image/png",
            pngBytes()
        )
    }

    @kotlin.Throws(Exception::class)
    private fun pngBytes(): ByteArray {
        val image = BufferedImage(640, 360, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            graphics.setColor(Color.WHITE)
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight())
            graphics.setColor(Color.BLACK)
            graphics.drawLine(40, 300, 600, 80)
            graphics.drawLine(40, 300, 40, 40)
            graphics.drawLine(40, 300, 620, 300)
        } finally {
            graphics.dispose()
        }
        ByteArrayOutputStream().use { output ->
            ImageIO.write(image, "png", output)
            return output.toByteArray()
        }
    }

    @kotlin.Throws(Exception::class)
    private fun jpegBytes(width: Int, height: Int): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        try {
            graphics.setColor(Color.WHITE)
            graphics.fillRect(0, 0, image.getWidth(), image.getHeight())
            graphics.setColor(Color.BLACK)
            graphics.drawLine(0, 0, image.getWidth() - 1, 0)
            graphics.drawLine(0, 0, 0, image.getHeight() - 1)
        } finally {
            graphics.dispose()
        }
        ByteArrayOutputStream().use { output ->
            ImageIO.write(image, "jpg", output)
            return output.toByteArray()
        }
    }

    @kotlin.Throws(Exception::class)
    private fun withExifOrientation(jpegBytes: ByteArray, orientation: Int): ByteArray {
        ByteArrayOutputStream().use { output ->
            output.write(jpegBytes, 0, 2)
            output.write(exifOrientationSegment(orientation))
            output.write(jpegBytes, 2, jpegBytes.size - 2)
            return output.toByteArray()
        }
    }

    @kotlin.Throws(Exception::class)
    private fun exifOrientationSegment(orientation: Int): ByteArray {
        val tiff = ByteArray(26)
        tiff[0] = 'M'.code.toByte()
        tiff[1] = 'M'.code.toByte()
        writeShort(tiff, 2, 42)
        writeInt(tiff, 4, 8)
        writeShort(tiff, 8, 1)
        writeShort(tiff, 10, 0x0112)
        writeShort(tiff, 12, 3)
        writeInt(tiff, 14, 1)
        writeShort(tiff, 18, orientation)
        writeShort(tiff, 20, 0)
        writeInt(tiff, 22, 0)

        ByteArrayOutputStream().use { output ->
            val payloadLength = 6 + tiff.size
            output.write(0xFF)
            output.write(0xE1)
            writeShort(output, payloadLength + 2)
            output.write(byteArrayOf('E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte(), 0, 0))
            output.write(tiff)
            return output.toByteArray()
        }
    }

    private fun writeShort(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = ((value ushr 8) and 0xFF).toByte()
        bytes[offset + 1] = (value and 0xFF).toByte()
    }

    @kotlin.Throws(Exception::class)
    private fun withPngChunk(png: ByteArray, type: String, data: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(png, 0, 33)
        val chunk = ByteArray(data.size + 12)
        writeInt(chunk, 0, data.size)
        for (i in 0..3) chunk[i + 4] = type.get(i).code.toByte()
        System.arraycopy(data, 0, chunk, 8, data.size)
        val crc = CRC32()
        crc.update(chunk, 4, data.size + 4)
        writeInt(chunk, data.size + 8, crc.getValue().toInt())
        output.write(chunk)
        output.write(png, 33, png.size - 33)
        return output.toByteArray()
    }

    private fun writeInt(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = ((value ushr 24) and 0xFF).toByte()
        bytes[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        bytes[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        bytes[offset + 3] = (value and 0xFF).toByte()
    }

    private fun writeShort(output: ByteArrayOutputStream, value: Int) {
        output.write((value ushr 8) and 0xFF)
        output.write(value and 0xFF)
    }
}
