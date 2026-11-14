package wcwdfu.weasel.chat.storage

import org.springframework.http.HttpStatus
import org.springframework.web.multipart.MultipartFile
import wcwdfu.weasel.chat.service.ChatApiException
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import javax.imageio.ImageIO

/** Shared upload validation; validation never writes an attachment or changes its bytes.  */
object ImageUploadValidator {
    fun validate(file: MultipartFile?, maxBytes: Long, maxPixels: Long): Image {
        if (file == null || file.isEmpty()) throw invalid(
            "Image file is required.",
            java.util.Map.of<String, Any?>("parameter", "image")
        )
        if (file.getSize() > maxBytes) throw invalid(
            "Image file is too large.",
            java.util.Map.of<String, Any?>("maxImageBytes", maxBytes)
        )
        val mime = if (file.getContentType() == null) "" else file.getContentType()!!.trim { it <= ' ' }.lowercase()
        if ("image/png" != mime && "image/jpeg" != mime) {
            throw invalid("Only PNG and JPEG image attachments are supported.", java.util.Map.of<String, Any?>("mimeType", mime))
        }
        try {
            file.getInputStream().use { stream ->
                val bytes: ByteArray = stream.readNBytes(Math.toIntExact(maxBytes + 1))
                if (bytes.size > maxBytes) throw invalid(
                    "Image file is too large.",
                    java.util.Map.of<String, Any?>("maxImageBytes", maxBytes)
                )
                return Image(bytes, mime, decode(bytes, mime, maxPixels))
            }
        } catch (exception: ChatApiException) {
            throw exception
        } catch (exception: Exception) {
            throw invalid("Image file could not be decoded.", java.util.Map.of<String, Any?>("mimeType", mime))
        }
    }

    @kotlin.Throws(Exception::class)
    private fun decode(bytes: ByteArray, mime: String, maxPixels: Long): BufferedImage {
        ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { input ->
            val readers = ImageIO.getImageReaders(input)
            if (!readers.hasNext()) throw invalid(
                "Image file could not be decoded.",
                java.util.Map.of<String, Any?>("mimeType", mime)
            )
            val reader = readers.next()
            try {
                val decodedMime = when (reader.getFormatName().lowercase()) {
                    "jpeg", "jpg" -> "image/jpeg"
                    "png" -> "image/png"
                    else -> ""
                }
                if (mime != decodedMime) throw invalid(
                    "Image format does not match its MIME type.",
                    java.util.Map.of<String, Any?>("mimeType", mime)
                )
                if ("image/png" == mime && pngChunkOffset(bytes, "acTL") >= 0) {
                    throw invalid(
                        "Animated image attachments are not supported.",
                        java.util.Map.of<String, Any?>("mimeType", mime)
                    )
                }
                reader.setInput(input)
                val pixels = Math.multiplyExact(reader.getWidth(0).toLong(), reader.getHeight(0).toLong())
                if (pixels > maxPixels) {
                    throw invalid(
                        "Image dimensions are too large.",
                        java.util.Map.of<String, Any?>("maxPixelCount", maxPixels, "pixelCount", pixels)
                    )
                }
                val image = reader.read(0)
                if (image == null) throw invalid(
                    "Image file could not be decoded.",
                    java.util.Map.of<String, Any?>("mimeType", mime)
                )
                return image
            } finally {
                reader.dispose()
            }
        }
    }

    fun pngChunkOffset(bytes: ByteArray, type: String): Int {
        var offset = 8
        while (offset + 12L <= bytes.size) {
            val length = Integer.toUnsignedLong(ByteBuffer.wrap(bytes, offset, 4).getInt())
            if (offset + 12L + length > bytes.size) return -1
            if (bytes[offset + 4] == type.get(0).code.toByte() && bytes[offset + 5] == type.get(1).code.toByte() && bytes[offset + 6] == type.get(
                    2
                ).code.toByte() && bytes[offset + 7] == type.get(3).code.toByte()
            ) return offset
            offset += (12L + length).toInt()
        }
        return -1
    }

    private fun invalid(message: String?, details: MutableMap<String, Any?>?): ChatApiException {
        return ChatApiException(HttpStatus.BAD_REQUEST, "CHAT_INVALID_REQUEST", message, details)
    }

    @kotlin.jvm.JvmRecord
    data class Image(val bytes: ByteArray?, val mimeType: String?, val decoded: BufferedImage?)
}
