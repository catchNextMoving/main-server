package wcwdfu.weasel.community.service

import kotlin.math.max
import java.util.ArrayList
import java.util.Comparator
import java.util.HashMap
import java.util.HashSet
import java.util.UUID

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.domain.PageRequest
import org.springframework.http.HttpStatus
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.multipart.MultipartFile
import wcwdfu.weasel.community.api.response.CommunityAttachmentUploadResponse
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.domain.CommunityPostAttachment
import wcwdfu.weasel.community.infra.CommunityPostAttachmentRepository
import wcwdfu.weasel.community.storage.CommunityAttachmentStorage
import wcwdfu.weasel.community.storage.StoredCommunityImage
import wcwdfu.weasel.community.storage.StoredCommunityImageContent
import java.time.Duration
import java.time.Instant
import java.util.*
import java.util.function.Supplier

@Service
class CommunityAttachmentService(
    private val attachmentRepository: CommunityPostAttachmentRepository,
    private val storage: CommunityAttachmentStorage,
    private val authorizationPolicy: CommunityAuthorizationPolicy,
    private val deletionService: CommunityAttachmentDeletionService,
    @Value("\${app.community.attachment-storage.max-total-image-bytes:10485760}") maxTotalImageBytes: Long,
    @Value("\${app.community.attachment-storage.cleanup-batch-size:500}") cleanupBatchSize: Int
) {
    private val maxTotalImageBytes: Long
    private val cleanupBatchSize: Int

    init {
        this.maxTotalImageBytes = if (maxTotalImageBytes > 0) maxTotalImageBytes else 10L * 1024L * 1024L
        this.cleanupBatchSize = max(1, cleanupBatchSize)
    }

    @Transactional
    fun upload(actor: CommunityActor, file: MultipartFile?): CommunityAttachmentUploadResponse {
        val stored = storage.storeImage(actor.userId(), file)
        try {
            val attachment: CommunityPostAttachment = attachmentRepository.saveAndFlush<CommunityPostAttachment>(
                wcwdfu.weasel.community.domain.CommunityPostAttachment(
                    stored.id, actor.user, stored.storageProvider, stored.storageKey,
                    stored.originalFileName, stored.contentType, stored.fileSizeBytes
                )
            )
            deleteStoredOnRollback(stored)
            return uploadResponse(attachment)
        } catch (exception: RuntimeException) {
            try { deletionService.enqueueAfterRollback(stored.storageProvider, stored.storageKey) } catch (cleanupException: RuntimeException) {
                exception.addSuppressed(cleanupException)
            }
            throw exception
        }
    }

    private fun deleteStoredOnRollback(stored: StoredCommunityImage) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCompletion(status: Int) {
                if (status != TransactionSynchronization.STATUS_COMMITTED) {
                    deletionService.enqueueAfterRollback(stored.storageProvider, stored.storageKey)
                }
            }
        })
    }

    @Transactional
    fun deleteUnused(actor: CommunityActor, attachmentId: UUID?) {
        val attachment = attachmentRepository.findWithRelationsById(attachmentId)
            .orElseThrow<CommunityApiException>(Supplier { notFound() })
        authorizationPolicy.requireCanManage(actor, attachment.uploader!!)
        if (attachment.post != null) {
            throw CommunityApiException(
                HttpStatus.CONFLICT,
                "COMMUNITY_ATTACHMENT_IN_USE",
                "게시글에 연결된 이미지는 직접 삭제할 수 없습니다."
            )
        }
        enqueueDeletion(attachment)
        attachmentRepository.delete(attachment)
    }

    @Transactional(readOnly = true)
    fun content(attachmentId: UUID?): StoredCommunityImageContent? {
        val attachment = attachmentRepository.findWithRelationsById(attachmentId)
            .orElseThrow<CommunityApiException>(Supplier { notFound() })
        if (attachment.post != null && attachment.post!!.deleted) throw notFound()
        return storage.load(
            attachment.storageProvider, attachment.storageKey!!,
            attachment.contentType, attachment.fileSizeBytes
        )
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun attachToPost(post: CommunityPost, actor: CommunityActor, attachmentIds: MutableList<UUID>?) {
        val ids = if (attachmentIds == null) mutableListOf<UUID>() else java.util.List.copyOf<UUID>(attachmentIds)
        if (ids.size > 5) {
            throw CommunityApiException(
                HttpStatus.BAD_REQUEST,
                "COMMUNITY_ATTACHMENT_COUNT_EXCEEDED",
                "게시글에는 이미지를 최대 5개까지 첨부할 수 있습니다."
            )
        }
        if (HashSet<UUID>(ids).size != ids.size) {
            throw CommunityApiException(
                HttpStatus.BAD_REQUEST,
                "COMMUNITY_ATTACHMENT_DUPLICATED",
                "같은 이미지를 중복해서 첨부할 수 없습니다."
            )
        }
        val lockedById: MutableMap<UUID, CommunityPostAttachment> = HashMap<UUID, CommunityPostAttachment>()
        ids.stream().sorted(Comparator.naturalOrder<UUID?>()).forEach { id: UUID ->
            lockedById.put(
                id,
                attachmentRepository.findLockedWithRelationsById(id)
                    .orElseThrow<CommunityApiException>(Supplier { this.notFound() })
            )
        }

        val attachments: MutableList<CommunityPostAttachment> = ArrayList<CommunityPostAttachment>(ids.size)
        var totalImageBytes = 0L
        for (index in ids.indices) {
            val attachment: CommunityPostAttachment = lockedById.get(ids.get(index))!!
            val alreadyAttachedToThisPost = attachment.post != null
                    && post.id == attachment.post!!.id
            if (!alreadyAttachedToThisPost && actor.userId() != attachment.uploader!!.id) {
                throw CommunityApiException(HttpStatus.FORBIDDEN, "COMMUNITY_FORBIDDEN", "본인이 업로드한 이미지만 첨부할 수 있습니다.")
            }
            if (attachment.post != null && post.id != attachment.post!!.id) {
                throw CommunityApiException(
                    HttpStatus.CONFLICT,
                    "COMMUNITY_ATTACHMENT_IN_USE",
                    "이미 사용 중인 첨부 파일입니다."
                )
            }
            if (attachment.fileSizeBytes > maxTotalImageBytes - totalImageBytes) {
                throw CommunityApiException(
                    HttpStatus.CONTENT_TOO_LARGE,
                    "COMMUNITY_ATTACHMENT_TOTAL_SIZE_EXCEEDED",
                    "첨부 이미지의 전체 용량은 10MB 이하여야 합니다."
                )
            }
            totalImageBytes += attachment.fileSizeBytes
            attachments.add(attachment)
        }
        for (index in attachments.indices) {
            val attachment = attachments.get(index)
            attachment.attachTo(post, index)
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    fun replacePostAttachments(post: CommunityPost, actor: CommunityActor, attachmentIds: MutableList<UUID>?) {
        if (attachmentIds == null) return
        val requested: MutableSet<UUID> = HashSet<UUID>(attachmentIds)
        val current = attachmentRepository.findAllByPostIdOrderBySortOrderAsc(post.id)
        for (attachment in current) {
            if (!requested.contains(attachment.id)) {
                enqueueDeletion(attachment)
                attachmentRepository.delete(attachment)
            }
        }
        attachToPost(post, actor, attachmentIds)
    }

    @Scheduled(
        cron = "\${app.community.attachment-storage.cleanup-cron:0 0 4 * * *}",
        zone = "\${app.community.attachment-storage.cleanup-zone:Asia/Seoul}"
    )
    @SchedulerLock(
        name = "weasel:api:community-unused-attachment-cleanup",
        lockAtMostFor = "30m",
        lockAtLeastFor = "5m"
    )
    @Transactional
    fun cleanupUnused() {
        val cutoff = Instant.now().minus(Duration.ofHours(24))
        val unused: MutableList<CommunityPostAttachment> = ArrayList<CommunityPostAttachment>(
            attachmentRepository.findAllByPostIsNullAndCreatedAtBeforeOrderByCreatedAtAsc(
                cutoff,
                PageRequest.of(0, cleanupBatchSize)
            )
        )
        unused.forEach({ attachment: CommunityPostAttachment -> this.enqueueDeletion(attachment) })
        attachmentRepository.deleteAll(unused)
    }

    private fun uploadResponse(attachment: CommunityPostAttachment): CommunityAttachmentUploadResponse {
        return CommunityAttachmentUploadResponse(
            attachment.id.toString(), attachment.originalFileName, contentUrl(attachment.id),
            attachment.contentType, attachment.fileSizeBytes, attachment.sortOrder
        )
    }

    private fun enqueueDeletion(attachment: CommunityPostAttachment) {
        deletionService.enqueue(attachment.storageProvider, attachment.storageKey)
    }

    private fun notFound(): CommunityApiException {
        return CommunityApiException(HttpStatus.NOT_FOUND, "COMMUNITY_ATTACHMENT_NOT_FOUND", "첨부 파일을 찾을 수 없습니다.")
    }

    companion object {
        const val CONTENT_PATH: String = "/api/v1/community/attachments/images/%s/content"
        fun contentUrl(id: UUID?): String? { return CONTENT_PATH.format(id) }
    }
}
