package wcwdfu.weasel.community.storage

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.mock.web.MockMultipartFile
import wcwdfu.weasel.community.service.CommunityApiException
import java.nio.file.Files
import java.nio.file.Path

class LocalCommunityAttachmentStorageTest {
    @TempDir
    lateinit var tempDir: Path

    @Test
    fun missingImageKeepsTheBadRequestContract() {
        val storage = LocalCommunityAttachmentStorage(tempDir.toString(), 1024)
        Assertions.assertThatThrownBy { storage.storeImage(7L, null) }
            .isInstanceOfSatisfying(CommunityApiException::class.java) {
                Assertions.assertThat(it.status.value()).isEqualTo(400)
                Assertions.assertThat(it.code).isEqualTo("COMMUNITY_IMAGE_REQUIRED")
            }
    }

    @Test
    fun storesWebpOnlyWhenSignatureMatches() {
        val webp = byteArrayOf(
            'R'.code.toByte(),
            'I'.code.toByte(),
            'F'.code.toByte(),
            'F'.code.toByte(),
            0,
            0,
            0,
            0,
            'W'.code.toByte(),
            'E'.code.toByte(),
            'B'.code.toByte(),
            'P'.code.toByte(),
            'V'.code.toByte(),
            'P'.code.toByte(),
            '8'.code.toByte()
        )
        val storage = LocalCommunityAttachmentStorage(tempDir.toString(), 1024)

        val stored = storage.storeImage(
            7L,
            MockMultipartFile("file", "chart.webp", "image/webp", webp)
        )

        Assertions.assertThat(stored.contentType).isEqualTo("image/webp")
        Assertions.assertThat(stored.storageKey).startsWith("community-attachments/")
        Assertions.assertThat(Files.isRegularFile(tempDir.resolve(stored.storageKey))).isTrue()
        Assertions.assertThat(
            storage.load(
                "LOCAL",
                stored.storageKey!!,
                stored.contentType,
                stored.fileSizeBytes
            ).resource!!.exists()
        )
            .isTrue()
    }

    @Test
    fun rejectsSpoofedContentType() {
        val storage = LocalCommunityAttachmentStorage(tempDir.toString(), 1024)

        Assertions.assertThatThrownBy(ThrowingCallable {
            storage.storeImage(
                7L,
                MockMultipartFile("file", "fake.png", "image/png", "not-an-image".toByteArray())
            )
        }).isInstanceOf(CommunityApiException::class.java)
            .extracting("status.value")
            .isEqualTo(415)
    }

    @Test
    fun rejectsOversizedFile() {
        val storage = LocalCommunityAttachmentStorage(tempDir.toString(), 4)

        Assertions.assertThatThrownBy(ThrowingCallable {
            storage.storeImage(
                7L,
                MockMultipartFile(
                    "file",
                    "large.jpg",
                    "image/jpeg",
                    byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 1, 2)
                )
            )
        }).isInstanceOf(CommunityApiException::class.java)
            .extracting("status.value")
            .isEqualTo(413)
    }
}
