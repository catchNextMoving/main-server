package wcwdfu.weasel.chat.service

import java.util.Optional

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.Mockito
import org.springframework.http.HttpStatus
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.chat.domain.ChatAttachment
import wcwdfu.weasel.chat.domain.ChatAttachmentType
import wcwdfu.weasel.chat.infra.ChatAttachmentRepository
import wcwdfu.weasel.chat.storage.ChatAttachmentStorage
import java.util.*
import java.util.function.Consumer

class ChatAttachmentServiceTest {
    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun deletesOriginalContentWithoutVariantMetadata(explicitNull: Boolean) {
        val repository = Mockito.mock(ChatAttachmentRepository::class.java)
        val storage = Mockito.mock(ChatAttachmentStorage::class.java)
        val service = ChatAttachmentService(repository, storage)

        service.deleteStoredContent(attachmentWithoutVariants(explicitNull))

        Mockito.verify(storage).delete("LOCAL", "display.jpg")
        Mockito.verifyNoMoreInteractions(storage)
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun deletesThreadAttachmentsWithoutVariantMetadata(explicitNull: Boolean) {
        val repository = Mockito.mock(ChatAttachmentRepository::class.java)
        val storage = Mockito.mock(ChatAttachmentStorage::class.java)
        val service = ChatAttachmentService(repository, storage)
        org.mockito.kotlin.whenever(repository.findByMessageThreadIdOrderByIdAsc(10L))
            .thenReturn(mutableListOf(attachmentWithoutVariants(explicitNull)))

        service.deleteStoredForThreadAfterCommit(10L)

        Mockito.verify(storage).delete("LOCAL", "display.jpg")
    }

    @ParameterizedTest
    @ValueSource(booleans = [false, true])
    fun reportsMissingPreviewWithoutVariantMetadata(explicitNull: Boolean) {
        val repository = Mockito.mock(ChatAttachmentRepository::class.java)
        val storage = Mockito.mock(ChatAttachmentStorage::class.java)
        val service = ChatAttachmentService(repository, storage)
        org.mockito.kotlin.whenever(repository.findByIdAndMessageThreadUserAccountId(30L, 1L))
            .thenReturn(Optional.of(attachmentWithoutVariants(explicitNull)))

        Assertions.assertThatThrownBy { service.content(1L, 30L, "preview") }
            .isInstanceOfSatisfying(ChatApiException::class.java) { exception ->
                Assertions.assertThat(exception.status).isEqualTo(HttpStatus.NOT_FOUND)
                Assertions.assertThat(exception.code).isEqualTo("CHAT_ATTACHMENT_VARIANT_NOT_FOUND")
            }
        Mockito.verifyNoInteractions(storage)
    }

    private fun attachmentWithoutVariants(explicitNull: Boolean): ChatAttachment {
        val metadata = mutableMapOf<String, Any?>("originalMimeType" to "image/png")
        if (explicitNull) metadata["variants"] = null
        val attachment = ChatAttachment(
            null, ChatAttachmentType.IMAGE, "LOCAL", "display.jpg", "upload.png",
            "image/jpeg", 100L, 10, 10, null, metadata
        )
        ReflectionTestUtils.setField(attachment, "id", 30L)
        return attachment
    }

    @ParameterizedTest
    @ValueSource(strings = ["display", "preview"])
    fun rejectedImagesCannotBeReadEvenBeforePhysicalDeletion(variant: String?) {
        val repository: ChatAttachmentRepository =
            Mockito.mock<ChatAttachmentRepository>(ChatAttachmentRepository::class.java)
        val storage: ChatAttachmentStorage? = Mockito.mock<ChatAttachmentStorage>(ChatAttachmentStorage::class.java)
        val service = ChatAttachmentService(repository, storage!!)
        val attachment = ChatAttachment(
            null, ChatAttachmentType.IMAGE, "LOCAL", "display.jpg", "upload.png",
            "image/jpeg", 100L, 10, 10, null, java.util.Map.of<String, Any?>()
        )
        attachment.requireImageReplacement()
        org.mockito.kotlin.whenever(repository.findByIdAndMessageThreadUserAccountId(30L, 1L))
            .thenReturn(
                Optional.of<ChatAttachment>(attachment)
            )

        Assertions.assertThatThrownBy(ThrowingCallable { service.content(1L, 30L, variant) })
            .isInstanceOfSatisfying<ChatApiException?>(
                ChatApiException::class.java,
                Consumer { exception: ChatApiException ->
                    Assertions.assertThat<HttpStatus?>(exception.status).isEqualTo(HttpStatus.NOT_FOUND)
                    Assertions.assertThat(exception.code).isEqualTo("CHAT_ATTACHMENT_NOT_FOUND")
                })
        Mockito.verifyNoInteractions(storage)
    }
}
