package wcwdfu.weasel.community.service

import java.util.Optional
import java.util.UUID

import org.assertj.core.api.Assertions
import org.assertj.core.api.ThrowableAssert.ThrowingCallable
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.test.util.ReflectionTestUtils
import tools.jackson.databind.ObjectMapper
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.domain.CommunityPostAttachment
import wcwdfu.weasel.community.infra.CommunityPostAttachmentRepository
import wcwdfu.weasel.community.storage.CommunityAttachmentStorage
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant
import java.util.*

class CommunityAttachmentServiceTest {
    private val attachmentRepository: CommunityPostAttachmentRepository =
        Mockito.mock<CommunityPostAttachmentRepository>(
            CommunityPostAttachmentRepository::class.java
        )
    private val storage: CommunityAttachmentStorage? =
        Mockito.mock<CommunityAttachmentStorage>(CommunityAttachmentStorage::class.java)
    private val deletionService: CommunityAttachmentDeletionService? =
        Mockito.mock<CommunityAttachmentDeletionService>(CommunityAttachmentDeletionService::class.java)
    private var service: CommunityAttachmentService? = null
    private var user: UserAccount? = null
    private var actor: CommunityActor? = null
    private var post: CommunityPost? = null

    @BeforeEach
    fun setUp() {
        user = user(1L)
        actor = CommunityActor(user)
        post = CommunityPost(
            CommunityCategory.FREE, user, "title",
            ObjectMapper().createObjectNode().put("type", "doc"), "content", 1
        )
        ReflectionTestUtils.setField(post!!, "id", 10L)
        service = CommunityAttachmentService(
            attachmentRepository,
            storage!!,
            CommunityAuthorizationPolicy(),
            deletionService!!,
            TEN_MEGABYTES,
            500
        )
    }

    @Test
    fun forwardsMissingImagesToStorageValidation() {
        val invalid = CommunityApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "COMMUNITY_IMAGE_REQUIRED", "missing image")
        org.mockito.kotlin.whenever(storage!!.storeImage(1L, null)).thenThrow(invalid)
        Assertions.assertThatThrownBy { service!!.upload(actor!!, null) }.isSameAs(invalid)
        Mockito.verifyNoInteractions(attachmentRepository)
    }

    @Test
    fun attachmentsWhoseCombinedSizeIsExactlyTenMegabytesAreAccepted() {
        val first = attachment(5L * 1024L * 1024L)
        val second = attachment(5L * 1024L * 1024L)
        org.mockito.kotlin.whenever(attachmentRepository.findLockedWithRelationsById(first.id))
            .thenReturn(
                Optional.of<CommunityPostAttachment>(first)
            )
        org.mockito.kotlin.whenever(attachmentRepository.findLockedWithRelationsById(second.id))
            .thenReturn(
                Optional.of<CommunityPostAttachment>(second)
            )

        service!!.attachToPost(post!!, actor!!, java.util.List.of<UUID>(first.id, second.id))

        Assertions.assertThat<CommunityPost?>(first.post).isSameAs(post)
        Assertions.assertThat(first.sortOrder).isZero()
        Assertions.assertThat<CommunityPost?>(second.post).isSameAs(post)
        Assertions.assertThat(second.sortOrder).isEqualTo(1)
    }

    @Test
    fun attachmentsOverTenMegabytesAreRejectedBeforeAnyAttachmentIsLinked() {
        val first = attachment(6L * 1024L * 1024L)
        val second = attachment(5L * 1024L * 1024L)
        org.mockito.kotlin.whenever(attachmentRepository.findLockedWithRelationsById(first.id))
            .thenReturn(
                Optional.of<CommunityPostAttachment>(first)
            )
        org.mockito.kotlin.whenever(attachmentRepository.findLockedWithRelationsById(second.id))
            .thenReturn(
                Optional.of<CommunityPostAttachment>(second)
            )

        Assertions.assertThatThrownBy(ThrowingCallable {
            service!!.attachToPost(
                post!!,
                actor!!,
                java.util.List.of<UUID>(first.id, second.id)
            )
        })
            .isInstanceOf(CommunityApiException::class.java)
            .extracting("code")
            .isEqualTo("COMMUNITY_ATTACHMENT_TOTAL_SIZE_EXCEEDED")
        Assertions.assertThat<CommunityPost?>(first.post).isNull()
        Assertions.assertThat<CommunityPost?>(second.post).isNull()
    }

    @Test
    fun moreThanFiveAttachmentsAreRejected() {
        val attachmentIds = java.util.List.of<UUID>(
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID(),
            UUID.randomUUID()
        )

        Assertions.assertThatThrownBy(ThrowingCallable { service!!.attachToPost(post!!, actor!!, attachmentIds) })
            .isInstanceOf(CommunityApiException::class.java)
            .extracting("code")
            .isEqualTo("COMMUNITY_ATTACHMENT_COUNT_EXCEEDED")
    }

    @Test
    fun imageRemovedWhileEditingPostIsQueuedForReliableDeletion() {
        val attachment = attachment(1024L)
        attachment.attachTo(post, 0)
        org.mockito.kotlin.whenever(
            attachmentRepository.findAllByPostIdOrderBySortOrderAsc(
                post!!.id
            )
        )
            .thenReturn(java.util.List.of<CommunityPostAttachment>(attachment))

        service!!.replacePostAttachments(post!!, actor!!, mutableListOf<UUID>())

        Mockito.verify<CommunityPostAttachmentRepository>(attachmentRepository).delete(attachment)
        Mockito.verify<CommunityAttachmentDeletionService>(deletionService)
            .enqueue(attachment.storageProvider, attachment.storageKey)
    }

    private fun attachment(fileSizeBytes: Long): CommunityPostAttachment {
        val id = UUID.randomUUID()
        return CommunityPostAttachment(
            id,
            user,
            "LOCAL",
            "community-attachments/2026/08/1/" + id + ".png",
            "chart.png",
            "image/png",
            fileSizeBytes
        )
    }

    private fun user(id: Long?): UserAccount {
        val account = UserAccount(
            "sub-" + id,
            id.toString() + "@example.com",
            true,
            "user-" + id,
            "User",
            null,
            Instant.now()
        )
        ReflectionTestUtils.setField(account, "id", id)
        return account
    }

    companion object { private val TEN_MEGABYTES = 10L * 1024L * 1024L }
}
