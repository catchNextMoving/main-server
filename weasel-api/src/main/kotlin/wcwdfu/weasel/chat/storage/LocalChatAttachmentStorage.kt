package wcwdfu.weasel.chat.storage

import wcwdfu.weasel.common.text.isJavaBlank

import kotlin.math.min
import kotlin.math.max
import java.util.ArrayList
import java.util.Arrays
import java.util.HexFormat
import java.util.LinkedHashMap

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.io.Resource
import org.springframework.core.io.UrlResource
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import wcwdfu.weasel.chat.service.ChatApiException
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.net.MalformedURLException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.function.IntPredicate
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam

@Service
@ConditionalOnProperty(name = ["app.chat.attachment-storage.type"], havingValue = "local", matchIfMissing = true)
class LocalChatAttachmentStorage(
    @Value("\${app.chat.attachment-storage.local.base-path:storage/chat-attachments}") basePath: String?,
    @Value("\${app.chat.attachment-storage.max-image-bytes:8388608}") maxImageBytes: Long,
    @Value("\${app.chat.attachment-storage.max-pixel-count:16000000}") maxPixelCount: Long,
    @Value("\${app.chat.attachment-storage.display-long-edge:1920}") displayLongEdge: Int,
    @Value("\${app.chat.attachment-storage.display-jpeg-quality:86}") displayJpegQuality: Int,
    @Value("\${app.chat.attachment-storage.display-target-bytes:512000}") displayTargetBytes: Long,
    @Value("\${app.chat.attachment-storage.display-max-bytes:716800}") displayMaxBytes: Long,
    @Value("\${app.chat.attachment-storage.preview-long-edge:512}") previewLongEdge: Int,
    @Value("\${app.chat.attachment-storage.preview-jpeg-quality:76}") previewJpegQuality: Int,
    @Value("\${app.chat.attachment-storage.preview-target-bytes:102400}") previewTargetBytes: Long,
    @Value("\${app.chat.attachment-storage.preview-max-bytes:153600}") previewMaxBytes: Long,
    @Value("\${app.chat.attachment-storage.analysis-long-edge:4096}") analysisLongEdge: Int,
    @Value("\${app.chat.attachment-storage.analysis-jpeg-quality:95}") analysisJpegQuality: Int,
    @Value("\${app.chat.attachment-storage.analysis-max-bytes:8388608}") analysisMaxBytes: Long
) : ChatAttachmentStorage {
    private val basePath: Path
    private val maxImageBytes: Long
    private val maxPixelCount: Long
    private val displayLongEdge: Int
    private val displayJpegQuality: Float
    private val displayTargetBytes: Long
    private val displayMaxBytes: Long
    private val previewLongEdge: Int
    private val previewJpegQuality: Float
    private val previewTargetBytes: Long
    private val previewMaxBytes: Long
    private val analysisLongEdge: Int
    private val analysisJpegQuality: Float
    private val analysisMaxBytes: Long

    init {
        this.basePath = Path.of(basePath).toAbsolutePath().normalize()
        this.maxImageBytes = if (maxImageBytes > 0) maxImageBytes else DEFAULT_MAX_IMAGE_BYTES
        this.maxPixelCount = if (maxPixelCount > 0) maxPixelCount else DEFAULT_MAX_PIXEL_COUNT
        this.displayLongEdge = if (displayLongEdge > 0) displayLongEdge else DEFAULT_DISPLAY_LONG_EDGE
        this.displayJpegQuality = quality(displayJpegQuality, DEFAULT_DISPLAY_JPEG_QUALITY)
        this.displayTargetBytes = if (displayTargetBytes > 0) displayTargetBytes else DEFAULT_DISPLAY_TARGET_BYTES
        this.displayMaxBytes = if (displayMaxBytes > 0) displayMaxBytes else DEFAULT_DISPLAY_MAX_BYTES
        this.previewLongEdge = if (previewLongEdge > 0) previewLongEdge else DEFAULT_PREVIEW_LONG_EDGE
        this.previewJpegQuality = quality(previewJpegQuality, DEFAULT_PREVIEW_JPEG_QUALITY)
        this.previewTargetBytes = if (previewTargetBytes > 0) previewTargetBytes else DEFAULT_PREVIEW_TARGET_BYTES
        this.previewMaxBytes = if (previewMaxBytes > 0) previewMaxBytes else DEFAULT_PREVIEW_MAX_BYTES
        this.analysisLongEdge = if (analysisLongEdge > 0) analysisLongEdge else DEFAULT_ANALYSIS_LONG_EDGE
        this.analysisJpegQuality = quality(analysisJpegQuality, DEFAULT_ANALYSIS_JPEG_QUALITY)
        this.analysisMaxBytes = if (analysisMaxBytes > 0) analysisMaxBytes else DEFAULT_ANALYSIS_MAX_BYTES
    }

    override fun storeImage(userId: Long?, file: MultipartFile?, options: ImageStorageOptions?): StoredChatAttachment {
        val validated = ImageUploadValidator.validate(file, maxImageBytes, maxPixelCount)
        requireNotNull(file)
        val originalMimeType = validated.mimeType

        val writtenStorageKeys: MutableList<String> = ArrayList<String>()
        try {
            val createHighQualityVariant = options != null && options.createHighQualityVariant
            val originalBytes = validated.bytes
            val orientation = exifOrientation(originalBytes!!, originalMimeType)
            val originalImage = normalizeOrientation(validated.decoded!!, orientation)

            val originalWidth = originalImage.getWidth()
            val originalHeight = originalImage.getHeight()
            val attachmentUuid: String? = UUIDHolder.random()
            val now = LocalDate.now()
            val baseStorageKey: String? = "chat-attachments/%s/%s/%d/%s".format(
                now.format(DateTimeFormatter.ofPattern("yyyy")),
                now.format(DateTimeFormatter.ofPattern("MM")),
                userId,
                attachmentUuid
            )

            val display = encodeJpegWithinBudget(
                originalImage,
                longEdgeCandidates(displayLongEdge, 1600, 1280),
                qualityCandidates(displayJpegQuality, 0.82f, 0.78f, 0.74f),
                displayTargetBytes,
                displayMaxBytes,
                "display"
            )
            val preview = encodeJpegWithinBudget(
                originalImage,
                longEdgeCandidates(previewLongEdge, 384),
                qualityCandidates(previewJpegQuality, 0.70f, 0.64f),
                previewTargetBytes,
                previewMaxBytes,
                "preview"
            )
            val highQualityVariant = if (createHighQualityVariant)
                analysisImage(originalBytes, originalMimeType, originalImage, orientation)
            else
                null
            val analysisFilename = if (highQualityVariant == null)
                null
            else
                if ("image/png" == highQualityVariant.mimeType) "analysis.png" else "analysis.jpg"

            val displayStorageKey = baseStorageKey + "/display.jpg"
            val previewStorageKey = baseStorageKey + "/preview.jpg"
            val highQualityVariantStorageKey = if (createHighQualityVariant)
                "analysis-images/%s/%s/%d/%s/%s".format(
                    now.format(DateTimeFormatter.ofPattern("yyyy")),
                    now.format(DateTimeFormatter.ofPattern("MM")),
                    userId,
                    attachmentUuid,
                    analysisFilename
                )
            else
                null
            write(displayStorageKey, display.bytes!!)
            writtenStorageKeys.add(displayStorageKey)
            write(previewStorageKey, preview.bytes!!)
            writtenStorageKeys.add(previewStorageKey)
            if (highQualityVariant != null) {
                write(requireNotNull(highQualityVariantStorageKey), highQualityVariant.bytes!!)
                writtenStorageKeys.add(highQualityVariantStorageKey)
            }

            val metadataJson = metadataJson(
                file,
                originalMimeType,
                originalWidth,
                originalHeight,
                displayStorageKey,
                display,
                previewStorageKey,
                preview
            )

            return StoredChatAttachment(
                "IMAGE",
                PROVIDER,
                displayStorageKey,
                file.getOriginalFilename(),
                display.mimeType,
                display.fileSizeBytes,
                display.width,
                display.height,
                display.sha256,
                metadataJson,
                java.util.List.copyOf<String>(writtenStorageKeys),
                if (highQualityVariant == null)
                    null
                else
                    StoredImageVariant(
                        PROVIDER,
                        highQualityVariantStorageKey,
                        analysisFilename,
                        highQualityVariant.mimeType,
                        highQualityVariant.fileSizeBytes,
                        highQualityVariant.width,
                        highQualityVariant.height,
                        highQualityVariant.sha256
                    )
            )
        } catch (exception: ChatApiException) {
            deleteWritten(writtenStorageKeys)
            throw exception
        } catch (exception: Exception) {
            deleteWritten(writtenStorageKeys)
            throw ChatApiException(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "CHAT_ATTACHMENT_STORE_FAILED",
                "Failed to store chat attachment.",
                java.util.Map.of<String, Any?>("storageProvider", PROVIDER)
            )
        }
    }

    @kotlin.Throws(Exception::class)
    private fun analysisImage(
        originalBytes: ByteArray,
        mimeType: String?,
        image: BufferedImage,
        orientation: Int
    ): EncodedImage {
        if (orientation == 1 && max(
                image.getWidth(),
                image.getHeight()
            ) <= analysisLongEdge && originalBytes.size <= analysisMaxBytes
        ) {
            return EncodedImage(
                originalBytes, mimeType, image.getWidth(), image.getHeight(),
                originalBytes.size.toLong(), sha256(originalBytes)
            )
        }
        val longEdges = Arrays.stream(longEdgeCandidates(analysisLongEdge, 3072, 2560, 2048))
            .filter(IntPredicate { longEdge: Int -> longEdge <= analysisLongEdge }).toArray()
        return encodeJpegWithinMaxBytes(
            image, longEdges,
            qualityCandidates(analysisJpegQuality, 0.92f, 0.90f), analysisMaxBytes, "analysis"
        )
    }

    private fun normalizeOrientation(source: BufferedImage, orientation: Int): BufferedImage {
        if (orientation <= 1 || orientation > 8) return source
        val sourceWidth = source.getWidth()
        val sourceHeight = source.getHeight()
        val swapDimensions = orientation >= 5
        val targetWidth = if (swapDimensions) sourceHeight else sourceWidth
        val targetHeight = if (swapDimensions) sourceWidth else sourceHeight
        val target = BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB)

        for (y in 0..<sourceHeight) {
            for (x in 0..<sourceWidth) {
                val targetX: Int
                val targetY: Int
                when (orientation) {
                    2 -> {
                        targetX = sourceWidth - 1 - x
                        targetY = y
                    }

                    3 -> {
                        targetX = sourceWidth - 1 - x
                        targetY = sourceHeight - 1 - y
                    }

                    4 -> {
                        targetX = x
                        targetY = sourceHeight - 1 - y
                    }

                    5 -> {
                        targetX = y
                        targetY = x
                    }

                    6 -> {
                        targetX = sourceHeight - 1 - y
                        targetY = x
                    }

                    7 -> {
                        targetX = sourceHeight - 1 - y
                        targetY = sourceWidth - 1 - x
                    }

                    8 -> {
                        targetX = y
                        targetY = sourceWidth - 1 - x
                    }

                    else -> throw IllegalArgumentException("Unsupported EXIF orientation: " + orientation)
                }
                target.setRGB(targetX, targetY, source.getRGB(x, y))
            }
        }
        return target
    }

    private fun exifOrientation(bytes: ByteArray, mimeType: String?): Int {
        if ("image/png" == mimeType) {
            val offset = ImageUploadValidator.pngChunkOffset(bytes, "eXIf")
            return if (offset < 0) 1 else tiffOrientation(
                bytes,
                offset + 8,
                readUnsignedInt(bytes, offset, false).toInt()
            )
        }
        if ("image/jpeg" != mimeType || bytes.size < 4) return 1
        if (unsignedByte(bytes, 0) != 0xFF || unsignedByte(bytes, 1) != 0xD8) return 1

        var offset = 2
        while (offset + 4 <= bytes.size) {
            if (unsignedByte(bytes, offset) != 0xFF) return 1
            while (offset < bytes.size && unsignedByte(bytes, offset) == 0xFF) offset++
            if (offset >= bytes.size) return 1
            val marker = unsignedByte(bytes, offset++)
            if (marker == 0xDA || marker == 0xD9) return 1
            if (marker >= 0xD0 && marker <= 0xD7) continue
            if (offset + 2 > bytes.size) return 1

            val segmentLength = readUnsignedShort(bytes, offset, false)
            offset += 2
            if (segmentLength < 2) return 1
            val segmentStart = offset
            val segmentDataLength = segmentLength - 2
            if (segmentStart + segmentDataLength > bytes.size) return 1
            if (marker == 0xE1 && hasExifHeader(bytes, segmentStart, segmentDataLength)) {
                return tiffOrientation(bytes, segmentStart + 6, segmentDataLength - 6)
            }
            offset = segmentStart + segmentDataLength
        }
        return 1
    }

    private fun hasExifHeader(bytes: ByteArray, offset: Int, length: Int): Boolean {
        return length >= 14 && bytes[offset] == 'E'.code.toByte() && bytes[offset + 1] == 'x'.code.toByte() && bytes[offset + 2] == 'i'.code.toByte() && bytes[offset + 3] == 'f'.code.toByte() && bytes[offset + 4].toInt() == 0 && bytes[offset + 5].toInt() == 0
    }

    private fun tiffOrientation(bytes: ByteArray, tiffStart: Int, tiffLength: Int): Int {
        if (tiffLength < 14 || tiffStart + tiffLength > bytes.size) return 1

        val littleEndian: Boolean
        if (bytes[tiffStart] == 'I'.code.toByte() && bytes[tiffStart + 1] == 'I'.code.toByte()) littleEndian = true else if (bytes[tiffStart] == 'M'.code.toByte() && bytes[tiffStart + 1] == 'M'.code.toByte()) {
            littleEndian = false
        } else {
            return 1
        }
        if (readUnsignedShort(bytes, tiffStart + 2, littleEndian) != 42) return 1

        val firstIfdOffset = readUnsignedInt(bytes, tiffStart + 4, littleEndian)
        if (firstIfdOffset < 8 || firstIfdOffset > tiffLength - 2L) return 1
        val ifdStart = tiffStart + firstIfdOffset.toInt()
        val entryCount = readUnsignedShort(bytes, ifdStart, littleEndian)
        val entriesStart = ifdStart + 2
        for (entryIndex in 0..<entryCount) {
            val entryOffset = entriesStart + entryIndex * 12
            if (entryOffset + 12 > tiffStart + tiffLength) return 1
            val tag = readUnsignedShort(bytes, entryOffset, littleEndian)
            val type = readUnsignedShort(bytes, entryOffset + 2, littleEndian)
            val count = readUnsignedInt(bytes, entryOffset + 4, littleEndian)
            if (tag == 0x0112 && type == 3 && count >= 1) {
                val orientation = readUnsignedShort(bytes, entryOffset + 8, littleEndian)
                return if (orientation >= 1 && orientation <= 8) orientation else 1
            }
        }
        return 1
    }

    private fun unsignedByte(bytes: ByteArray, offset: Int): Int { return bytes[offset].toInt() and 0xFF }

    private fun readUnsignedShort(bytes: ByteArray, offset: Int, littleEndian: Boolean): Int {
        if (littleEndian) return unsignedByte(bytes, offset) or (unsignedByte(bytes, offset + 1) shl 8)
        return (unsignedByte(bytes, offset) shl 8) or unsignedByte(bytes, offset + 1)
    }

    private fun readUnsignedInt(bytes: ByteArray, offset: Int, littleEndian: Boolean): Long {
        val first = readUnsignedShort(bytes, offset, littleEndian).toLong()
        val second = readUnsignedShort(bytes, offset + 2, littleEndian).toLong()
        if (littleEndian) return first or (second shl 16)
        return (first shl 16) or second
    }

    override fun load(
        storageProvider: String,
        storageKey: String,
        mimeType: String?,
        fileSizeBytes: Long
    ): StoredChatAttachmentContent {
        if (!PROVIDER.equals(storageProvider, ignoreCase = true)) {
            throw ChatApiException(
                HttpStatus.BAD_REQUEST,
                "CHAT_ATTACHMENT_STORAGE_UNSUPPORTED",
                "Attachment storage provider is not supported by this server.",
                java.util.Map.of<String, Any?>("storageProvider", storageProvider)
            )
        }

        val path = resolveStorageKey(storageKey)
        if (!Files.exists(path) || !Files.isRegularFile(path)) {
            throw ChatApiException(
                HttpStatus.NOT_FOUND,
                "CHAT_ATTACHMENT_NOT_FOUND",
                "Chat attachment file was not found.",
                java.util.Map.of<String, Any?>("storageKey", storageKey)
            )
        }

        try {
            val resource: Resource = UrlResource(path.toUri())
            return StoredChatAttachmentContent(resource, mimeType, fileSizeBytes)
        } catch (exception: MalformedURLException) {
            throw ChatApiException(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "CHAT_ATTACHMENT_READ_FAILED",
                "Failed to read chat attachment.",
                java.util.Map.of<String, Any?>("storageProvider", PROVIDER)
            )
        }
    }

    override fun delete(storageProvider: String?, storageKey: String) {
        if (!PROVIDER.equals(storageProvider, ignoreCase = true)) {
            log.warn(
                "Skipped chat attachment deletion because the storage provider is unsupported. "
                        + "storageProvider={}, storageKey={}",
                storageProvider,
                storageKey
            )
            return
        }
        try { Files.deleteIfExists(resolveStorageKey(storageKey)) } catch (exception: Exception) {
            log.warn(
                "Failed to delete chat attachment file. storageProvider={}, storageKey={}",
                storageProvider,
                storageKey,
                exception
            )
        }
    }

    private fun deleteWritten(storageKeys: MutableList<String>) {
        for (storageKey in storageKeys) delete(PROVIDER, storageKey)
    }

    @kotlin.Throws(Exception::class)
    private fun write(storageKey: String, bytes: ByteArray) {
        val target = resolveStorageKey(storageKey)
        Files.createDirectories(target.getParent())
        Files.write(target, bytes)
    }

    private fun metadataJson(
        file: MultipartFile,
        originalMimeType: String?,
        originalWidth: Int,
        originalHeight: Int,
        displayStorageKey: String?,
        display: EncodedImage,
        previewStorageKey: String?,
        preview: EncodedImage
    ): MutableMap<String, Any?> {
        val source: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        source.put("originalFilename", file.getOriginalFilename())
        source.put("originalMimeType", originalMimeType)
        source.put("originalFileSizeBytes", file.getSize())
        source.put("originalWidth", originalWidth)
        source.put("originalHeight", originalHeight)

        val variants: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        variants.put("display", variantMetadata(displayStorageKey, display))
        variants.put("preview", variantMetadata(previewStorageKey, preview))

        val metadataJson: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        metadataJson.put("source", source)
        metadataJson.put("variants", variants)
        return metadataJson
    }

    private fun variantMetadata(storageKey: String?, image: EncodedImage): MutableMap<String, Any?> {
        val metadata: MutableMap<String, Any?> = LinkedHashMap<String, Any?>()
        metadata.put("storageKey", storageKey)
        metadata.put("mimeType", image.mimeType)
        metadata.put("width", image.width)
        metadata.put("height", image.height)
        metadata.put("fileSizeBytes", image.fileSizeBytes)
        metadata.put("sha256", image.sha256)
        return metadata
    }

    @kotlin.Throws(Exception::class)
    private fun encodeJpegWithinBudget(
        source: BufferedImage,
        longEdgeCandidates: IntArray,
        qualityCandidates: FloatArray,
        targetBytes: Long,
        maxBytes: Long,
        variant: String
    ): EncodedImage {
        var firstUnderMax: EncodedImage? = null
        var smallest: EncodedImage? = null
        for (longEdge in longEdgeCandidates) {
            val resized = resize(source, longEdge)
            for (jpegQuality in qualityCandidates) {
                val encoded = encodeJpeg(resized, jpegQuality)
                if (smallest == null || encoded.fileSizeBytes < smallest.fileSizeBytes) smallest = encoded
                if (encoded.fileSizeBytes <= targetBytes) return encoded
                if (firstUnderMax == null && encoded.fileSizeBytes <= maxBytes) firstUnderMax = encoded
            }
        }
        if (firstUnderMax != null) return firstUnderMax
        val smallestBytes = if (smallest == null) 0 else smallest.fileSizeBytes
        throw invalidRequest(
            "Processed image variant is too large.",
            java.util.Map.of<String, Any?>("variant", variant, "maxBytes", maxBytes, "fileSizeBytes", smallestBytes)
        )
    }

    @kotlin.Throws(Exception::class)
    private fun encodeJpeg(image: BufferedImage, jpegQuality: Float): EncodedImage {
        val bytes = writeJpeg(image, jpegQuality)
        return EncodedImage(
            bytes,
            "image/jpeg",
            image.getWidth(),
            image.getHeight(),
            bytes.size.toLong(),
            sha256(bytes)
        )
    }

    @kotlin.Throws(Exception::class)
    private fun encodeJpegWithinMaxBytes(
        source: BufferedImage,
        longEdgeCandidates: IntArray,
        qualityCandidates: FloatArray,
        maxBytes: Long,
        variant: String
    ): EncodedImage {
        var smallest: EncodedImage? = null
        for (longEdge in longEdgeCandidates) {
            val resized = resize(source, longEdge)
            for (jpegQuality in qualityCandidates) {
                val encoded = encodeJpeg(resized, jpegQuality)
                if (smallest == null || encoded.fileSizeBytes < smallest.fileSizeBytes) smallest = encoded
                if (encoded.fileSizeBytes <= maxBytes) return encoded
            }
        }
        val smallestBytes = if (smallest == null) 0 else smallest.fileSizeBytes
        throw invalidRequest(
            "Processed image variant is too large.",
            java.util.Map.of<String, Any?>("variant", variant, "maxBytes", maxBytes, "fileSizeBytes", smallestBytes)
        )
    }

    @kotlin.Throws(Exception::class)
    private fun writeJpeg(image: BufferedImage, jpegQuality: Float): ByteArray {
        val rgbImage = BufferedImage(image.getWidth(), image.getHeight(), BufferedImage.TYPE_INT_RGB)
        val graphics = rgbImage.createGraphics()
        try {
            graphics.setColor(Color.WHITE)
            graphics.fillRect(0, 0, rgbImage.getWidth(), rgbImage.getHeight())
            graphics.drawImage(image, 0, 0, null)
        } finally {
            graphics.dispose()
        }

        val writers = ImageIO.getImageWritersByFormatName("jpg")
        check(writers.hasNext()) { "JPEG writer was not found." }
        val writer = writers.next()
        try {
            ByteArrayOutputStream().use { output ->
                ImageIO.createImageOutputStream(output).use { imageOutput ->
                    val writeParam = writer.getDefaultWriteParam()
                    writeParam.setCompressionMode(ImageWriteParam.MODE_EXPLICIT)
                    writeParam.setCompressionQuality(jpegQuality)
                    writer.setOutput(imageOutput)
                    writer.write(null, IIOImage(rgbImage, null, null), writeParam)
                    return output.toByteArray()
                }
            }
        } finally {
            writer.dispose()
        }
    }

    private fun resize(source: BufferedImage, longEdgeMax: Int): BufferedImage {
        val width = source.getWidth()
        val height = source.getHeight()
        val longEdge: Int = max(width, height)
        if (longEdge <= longEdgeMax) return source

        val scale = longEdgeMax.toDouble() / longEdge.toDouble()
        val targetWidth: Int = max(1, Math.round(width * scale).toInt())
        val targetHeight: Int = max(1, Math.round(height * scale).toInt())
        val target = BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_ARGB)
        val graphics = target.createGraphics()
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY)
            graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            graphics.drawImage(source, 0, 0, targetWidth, targetHeight, null)
        } finally {
            graphics.dispose()
        }
        return target
    }

    @kotlin.Throws(Exception::class)
    private fun sha256(bytes: ByteArray?): String? {
        val digest = MessageDigest.getInstance("SHA-256")
        return HexFormat.of().formatHex(digest.digest(bytes))
    }

    private fun resolveStorageKey(storageKey: String): Path {
        if (storageKey == null || storageKey.isJavaBlank()) {
            throw invalidRequest("storageKey is required.", java.util.Map.of<String, Any?>("parameter", "storageKey"))
        }
        val resolved = basePath.resolve(storageKey).normalize()
        if (!resolved.startsWith(basePath)) {
            throw invalidRequest("Invalid storageKey.", java.util.Map.of<String, Any?>("parameter", "storageKey"))
        }
        return resolved
    }

    private fun quality(configuredQuality: Int, defaultQuality: Int): Float {
        val quality = if (configuredQuality > 0) configuredQuality else defaultQuality
        return min(100, max(1, quality)) / 100.0f
    }

    private fun longEdgeCandidates(first: Int, vararg rest: Int): IntArray {
        val candidates: MutableList<Int> = ArrayList<Int>()
        addLongEdgeCandidate(candidates, first)
        for (candidate in rest) addLongEdgeCandidate(candidates, candidate)
        return candidates.stream().mapToInt { obj: Int -> obj.toInt() }.toArray()
    }

    private fun addLongEdgeCandidate(candidates: MutableList<Int>, candidate: Int) {
        if (candidate <= 0 || candidates.contains(candidate)) return
        candidates.add(candidate)
    }

    private fun qualityCandidates(first: Float, vararg rest: Float): FloatArray {
        val candidates: MutableList<Float> = ArrayList<Float>()
        addQualityCandidate(candidates, first)
        for (candidate in rest) addQualityCandidate(candidates, candidate)
        val result = FloatArray(candidates.size)
        for (i in candidates.indices) result[i] = candidates.get(i)
        return result
    }

    private fun addQualityCandidate(candidates: MutableList<Float>, candidate: Float) {
        val bounded: Float = min(1.0f, max(0.01f, candidate))
        if (!candidates.contains(bounded)) candidates.add(bounded)
    }

    private fun invalidRequest(message: String?, details: MutableMap<String, Any?>?): ChatApiException {
        return ChatApiException(
            HttpStatus.BAD_REQUEST,
            "CHAT_INVALID_REQUEST",
            message,
            details
        )
    }

    @kotlin.jvm.JvmRecord
    private data class EncodedImage(
        val bytes: ByteArray?,
        val mimeType: String?,
        val width: Int,
        val height: Int,
        val fileSizeBytes: Long,
        val sha256: String?
    )

    private object UUIDHolder {
        fun random(): String? { return UUID.randomUUID().toString() }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(LocalChatAttachmentStorage::class.java)

        private const val PROVIDER = "LOCAL"
        private val DEFAULT_MAX_IMAGE_BYTES = 8L * 1024L * 1024L
        private const val DEFAULT_MAX_PIXEL_COUNT = 16000000L
        private const val DEFAULT_DISPLAY_LONG_EDGE = 1920
        private const val DEFAULT_DISPLAY_JPEG_QUALITY = 86
        private val DEFAULT_DISPLAY_TARGET_BYTES = 500L * 1024L
        private val DEFAULT_DISPLAY_MAX_BYTES = 700L * 1024L
        private const val DEFAULT_PREVIEW_LONG_EDGE = 512
        private const val DEFAULT_PREVIEW_JPEG_QUALITY = 76
        private val DEFAULT_PREVIEW_TARGET_BYTES = 100L * 1024L
        private val DEFAULT_PREVIEW_MAX_BYTES = 150L * 1024L
        private const val DEFAULT_ANALYSIS_LONG_EDGE = 4096
        private const val DEFAULT_ANALYSIS_JPEG_QUALITY = 95
        private val DEFAULT_ANALYSIS_MAX_BYTES = 8L * 1024L * 1024L
    }
}
