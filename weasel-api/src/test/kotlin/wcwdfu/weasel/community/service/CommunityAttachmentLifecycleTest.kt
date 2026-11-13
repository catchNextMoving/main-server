package wcwdfu.weasel.community.service

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.verifyNoInteractions
import org.mockito.kotlin.whenever
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.multipart.MultipartFile
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.domain.CommunityPostAttachment
import wcwdfu.weasel.community.infra.CommunityPostAttachmentRepository
import wcwdfu.weasel.community.storage.CommunityAttachmentStorage
import wcwdfu.weasel.community.storage.StoredCommunityImage
import wcwdfu.weasel.user.account.domain.UserAccount
import wcwdfu.weasel.user.account.domain.UserRole
import java.time.Instant
import java.util.Optional
import java.util.UUID

class CommunityAttachmentLifecycleTest {
    private val repository = mock<CommunityPostAttachmentRepository>()
    private val storage = mock<CommunityAttachmentStorage>()
    private val deletion = mock<CommunityAttachmentDeletionService>()
    private val service = CommunityAttachmentService(repository, storage, CommunityAuthorizationPolicy(), deletion, 10_485_760L, 500)
    private val owner = user(1000L)
    private val post = CommunityPost(CommunityCategory.FREE, owner, "title", null, "content", 1)
        .also { ReflectionTestUtils.setField(it, "id", 2000L) }

    @Test
    fun anotherUserCannotClaimAnUnusedAttachment() {
        val attachment = attachment()
        whenever(repository.findLockedWithRelationsById(attachment.id)).thenReturn(Optional.of(attachment))
        assertThatThrownBy { service.attachToPost(post, CommunityActor(user(1001L)), mutableListOf(attachment.id!!)) }
            .isInstanceOf(CommunityApiException::class.java).extracting("code").isEqualTo("COMMUNITY_FORBIDDEN")
        assertThat(attachment.post).isNull()
    }

    @Test
    fun administratorCanRetainAnAuthorsAttachmentOnTheSamePost() {
        val attachment = attachment().also { it.attachTo(post, 2) }
        whenever(repository.findLockedWithRelationsById(attachment.id)).thenReturn(Optional.of(attachment))
        service.attachToPost(post, CommunityActor(user(1001L, UserRole.ADMIN)), mutableListOf(attachment.id!!))
        assertThat(attachment.post).isSameAs(post)
        assertThat(attachment.sortOrder).isZero()
    }

    @Test
    fun ownerCannotMoveAnAttachmentFromAnotherPost() {
        val otherPost = CommunityPost(CommunityCategory.FREE, owner, "other", null, "content", 1)
            .also { ReflectionTestUtils.setField(it, "id", 2001L) }
        val attachment = attachment().also { it.attachTo(otherPost, 0) }
        whenever(repository.findLockedWithRelationsById(attachment.id)).thenReturn(Optional.of(attachment))
        assertThatThrownBy { service.attachToPost(post, CommunityActor(owner), mutableListOf(attachment.id!!)) }
            .isInstanceOf(CommunityApiException::class.java).extracting("code").isEqualTo("COMMUNITY_ATTACHMENT_IN_USE")
        assertThat(attachment.post).isSameAs(otherPost)
    }

    @Test
    fun attachedImagesCannotBeDeletedDirectly() {
        val attachment = attachment().also { it.attachTo(post, 0) }
        whenever(repository.findWithRelationsById(attachment.id)).thenReturn(Optional.of(attachment))
        assertThatThrownBy { service.deleteUnused(CommunityActor(owner), attachment.id) }
            .isInstanceOf(CommunityApiException::class.java).extracting("code").isEqualTo("COMMUNITY_ATTACHMENT_IN_USE")
        verifyNoInteractions(deletion, storage)
    }

    @Test
    fun deletedPostImagesAreNotLoadedFromStorage() {
        val attachment = attachment().also { it.attachTo(post, 0) }
        post.delete()
        whenever(repository.findWithRelationsById(attachment.id)).thenReturn(Optional.of(attachment))
        assertThatThrownBy { service.content(attachment.id) }
            .isInstanceOf(CommunityApiException::class.java).extracting("code").isEqualTo("COMMUNITY_ATTACHMENT_NOT_FOUND")
        verifyNoInteractions(storage)
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun storedImagesAreCleanedUpOnlyWhenTheTransactionDoesNotCommit(committed: Boolean) {
        val file = mock<MultipartFile>()
        val image = storedImage()
        whenever(storage.storeImage(owner.id, file)).thenReturn(image)
        whenever(repository.saveAndFlush(any<CommunityPostAttachment>())).thenAnswer { it.getArgument<CommunityPostAttachment>(0) }
        TransactionSynchronizationManager.initSynchronization()
        try {
            service.upload(CommunityActor(owner), file)
            verifyNoInteractions(deletion)
            val status = if (committed) TransactionSynchronization.STATUS_COMMITTED else TransactionSynchronization.STATUS_ROLLED_BACK
            TransactionSynchronizationManager.getSynchronizations().forEach { it.afterCompletion(status) }
            if (committed) verifyNoInteractions(deletion)
            else verify(deletion).enqueueAfterRollback(image.storageProvider, image.storageKey)
        } finally { TransactionSynchronizationManager.clearSynchronization() }
    }

    @Test
    fun persistenceFailureQueuesStoredImageCleanupAndPreservesTheOriginalError() {
        val file = mock<MultipartFile>()
        val image = storedImage()
        val failure = IllegalStateException("database unavailable")
        whenever(storage.storeImage(owner.id, file)).thenReturn(image)
        whenever(repository.saveAndFlush(any<CommunityPostAttachment>())).thenThrow(failure)
        assertThatThrownBy { service.upload(CommunityActor(owner), file) }.isSameAs(failure)
        verify(deletion).enqueueAfterRollback(image.storageProvider, image.storageKey)
    }

    private fun attachment(): CommunityPostAttachment {
        val image = storedImage()
        return CommunityPostAttachment(image.id, owner, image.storageProvider, image.storageKey, image.originalFileName, image.contentType, image.fileSizeBytes)
    }

    private fun storedImage(): StoredCommunityImage {
        val id = UUID.randomUUID()
        return StoredCommunityImage(id, "LOCAL", "community-attachments/$id.png", "chart.png", "image/png", 1024L)
    }

    private fun user(id: Long, role: UserRole = UserRole.USER): UserAccount {
        val user = UserAccount("sub-$id", "$id@example.com", true, "user-$id", "User", null, Instant.now())
        ReflectionTestUtils.setField(user, "id", id)
        ReflectionTestUtils.setField(user, "role", role)
        return user
    }
}
