package wcwdfu.weasel.community.storage

import wcwdfu.weasel.common.text.isJavaBlank

import java.util.UUID

import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.core.io.Resource
import org.springframework.core.io.UrlResource
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.multipart.MultipartFile
import wcwdfu.weasel.community.service.CommunityApiException
import java.net.MalformedURLException
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.*

@Service
@ConditionalOnProperty(name = ["app.community.attachment-storage.type"], havingValue = "local", matchIfMissing = true)
class LocalCommunityAttachmentStorage(
    @Value("\${app.community.attachment-storage.local.base-path:storage}") basePath: String?,
    @Value("\${app.community.attachment-storage.max-image-bytes:10485760}") maxImageBytes: Long
) : CommunityAttachmentStorage {
    private val basePath: Path
    private val maxImageBytes: Long

    init {
        this.basePath = Path.of(basePath).toAbsolutePath().normalize()
        this.maxImageBytes = if (maxImageBytes > 0) maxImageBytes else 10L * 1024L * 1024L
    }

    override fun storeImage(userId: Long?, file: MultipartFile?): StoredCommunityImage {
        if (file == null || file.isEmpty()) {
            throw CommunityApiException(HttpStatus.BAD_REQUEST, "COMMUNITY_IMAGE_REQUIRED", "이미지 파일이 필요합니다.")
        }
        if (file.getSize() > maxImageBytes) {
            throw CommunityApiException(
                HttpStatus.CONTENT_TOO_LARGE,
                "COMMUNITY_IMAGE_TOO_LARGE",
                "이미지는 10MB를 초과할 수 없습니다."
            )
        }
        val contentType = normalizeContentType(file.getContentType())
        val bytes: ByteArray?
        try { bytes = file.getBytes() } catch (exception: Exception) {
            throw storageFailure()
        }
        if (!signatureMatches(contentType, bytes)) {
            throw CommunityApiException(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "COMMUNITY_IMAGE_TYPE_UNSUPPORTED",
                "JPEG, PNG, WebP 이미지만 업로드할 수 있습니다."
            )
        }

        val id = UUID.randomUUID()
        val today = LocalDate.now()
        val storageKey: String = "community-attachments/%d/%02d/%d/%s.%s".format(
            today.getYear(), today.getMonthValue(), userId, id, extension(contentType)
        )
        val target = resolve(storageKey)
        try {
            Files.createDirectories(target.getParent())
            Files.write(target, bytes)
            return StoredCommunityImage(
                id,
                PROVIDER,
                storageKey,
                safeFileName(file.getOriginalFilename()),
                contentType,
                bytes.size.toLong()
            )
        } catch (exception: Exception) {
            try { Files.deleteIfExists(target) } catch (cleanupException: Exception) {
                exception.addSuppressed(cleanupException)
            }
            throw storageFailure(exception)
        }
    }

    override fun load(
        provider: String?,
        storageKey: String,
        contentType: String?,
        fileSizeBytes: Long
    ): StoredCommunityImageContent {
        if (!PROVIDER.equals(provider, ignoreCase = true)) {
            throw CommunityApiException(
                HttpStatus.BAD_REQUEST,
                "COMMUNITY_IMAGE_STORAGE_UNSUPPORTED",
                "지원하지 않는 이미지 저장소입니다."
            )
        }
        val path = resolve(storageKey)
        if (!Files.isRegularFile(path)) {
            throw CommunityApiException(HttpStatus.NOT_FOUND, "COMMUNITY_IMAGE_NOT_FOUND", "이미지를 찾을 수 없습니다.")
        }
        try {
            val resource: Resource = UrlResource(path.toUri())
            return StoredCommunityImageContent(resource, contentType, fileSizeBytes)
        } catch (exception: MalformedURLException) {
            throw storageFailure()
        }
    }

    override fun delete(provider: String?, storageKey: String) {
        if (!PROVIDER.equals(provider, ignoreCase = true)) {
            throw CommunityStorageException("Unsupported community storage provider: " + provider)
        }
        try { Files.deleteIfExists(resolve(storageKey)) } catch (exception: Exception) {
            throw CommunityStorageException("Failed to delete community image: " + storageKey, exception)
        }
    }

    private fun normalizeContentType(value: String?): String {
        val normalized = if (value == null) "" else value.trim { it <= ' ' }.lowercase()
        return when (normalized) {
            "image/jpeg", "image/png", "image/webp" -> normalized
            else -> throw CommunityApiException(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                "COMMUNITY_IMAGE_TYPE_UNSUPPORTED",
                "JPEG, PNG, WebP 이미지만 업로드할 수 있습니다."
            )
        }
    }

    private fun signatureMatches(contentType: String, bytes: ByteArray): Boolean {
        return when (contentType) {
            "image/jpeg" -> bytes.size >= 3 && unsigned(bytes[0]) == 0xff && unsigned(bytes[1]) == 0xd8 && unsigned(
                bytes[2]
            ) == 0xff

            "image/png" -> bytes.size >= 8 && unsigned(bytes[0]) == 0x89 && bytes[1] == 'P'.code.toByte() && bytes[2] == 'N'.code.toByte() && bytes[3] == 'G'.code.toByte() && unsigned(
                bytes[4]
            ) == 0x0d && unsigned(bytes[5]) == 0x0a && unsigned(bytes[6]) == 0x1a && unsigned(bytes[7]) == 0x0a

            "image/webp" -> bytes.size >= 12 && bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() && bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() && bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
            else -> false
        }
    }

    private fun unsigned(value: Byte): Int { return value.toInt() and 0xff }

    private fun extension(contentType: String): String {
        return when (contentType) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            else -> "webp"
        }
    }

    private fun safeFileName(value: String?): String {
        var normalized = if (value == null) "image" else value.replace('\\', '/')
        normalized = normalized.substring(normalized.lastIndexOf('/') + 1).trim { it <= ' ' }
        if (normalized.isEmpty()) normalized = "image"
        return if (normalized.length > 255) normalized.substring(normalized.length - 255) else normalized
    }

    private fun resolve(storageKey: String): Path {
        if (storageKey == null || storageKey.isJavaBlank()) throw storageFailure()
        val resolved = basePath.resolve(storageKey).normalize()
        if (!resolved.startsWith(basePath)) throw storageFailure()
        return resolved
    }

    private fun storageFailure(): CommunityApiException {
        return CommunityApiException(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "COMMUNITY_IMAGE_STORAGE_FAILED",
            "이미지를 저장하거나 읽지 못했습니다."
        )
    }

    private fun storageFailure(cause: Throwable?): CommunityApiException {
        return CommunityApiException(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "COMMUNITY_IMAGE_STORAGE_FAILED",
            "이미지를 저장하거나 읽지 못했습니다.",
            cause
        )
    }

    companion object { private const val PROVIDER = "LOCAL" }
}
