package wcwdfu.weasel.community.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;
import wcwdfu.weasel.community.api.response.CommunityAttachmentUploadResponse;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.domain.CommunityPostAttachment;
import wcwdfu.weasel.community.infra.CommunityPostAttachmentRepository;
import wcwdfu.weasel.community.storage.CommunityAttachmentStorage;
import wcwdfu.weasel.community.storage.StoredCommunityImage;
import wcwdfu.weasel.community.storage.StoredCommunityImageContent;

@Service
public class CommunityAttachmentService {
    public static final String CONTENT_PATH = "/api/v1/community/attachments/images/%s/content";
    private final CommunityPostAttachmentRepository attachmentRepository;
    private final CommunityAttachmentStorage storage;
    private final CommunityAuthorizationPolicy authorizationPolicy;
    private final CommunityAttachmentDeletionService deletionService;
    private final long maxTotalImageBytes;
    private final int cleanupBatchSize;

    public CommunityAttachmentService(
        CommunityPostAttachmentRepository attachmentRepository,
        CommunityAttachmentStorage storage,
        CommunityAuthorizationPolicy authorizationPolicy,
        CommunityAttachmentDeletionService deletionService,
        @Value("${app.community.attachment-storage.max-total-image-bytes:10485760}") long maxTotalImageBytes,
        @Value("${app.community.attachment-storage.cleanup-batch-size:500}") int cleanupBatchSize
    ) {
        this.attachmentRepository = attachmentRepository;
        this.storage = storage;
        this.authorizationPolicy = authorizationPolicy;
        this.deletionService = deletionService;
        this.maxTotalImageBytes = maxTotalImageBytes > 0 ? maxTotalImageBytes : 10L * 1024L * 1024L;
        this.cleanupBatchSize = Math.max(1, cleanupBatchSize);
    }

    @Transactional
    public CommunityAttachmentUploadResponse upload(CommunityActor actor, MultipartFile file) {
        StoredCommunityImage stored = storage.storeImage(actor.userId(), file);
        try {
            CommunityPostAttachment attachment = attachmentRepository.saveAndFlush(new CommunityPostAttachment(
                stored.id(), actor.user(), stored.storageProvider(), stored.storageKey(),
                stored.originalFileName(), stored.contentType(), stored.fileSizeBytes()
            ));
            deleteStoredOnRollback(stored);
            return uploadResponse(attachment);
        } catch (RuntimeException exception) {
            try {
                deletionService.enqueueAfterRollback(stored.storageProvider(), stored.storageKey());
            } catch (RuntimeException cleanupException) {
                exception.addSuppressed(cleanupException);
            }
            throw exception;
        }
    }

    private void deleteStoredOnRollback(StoredCommunityImage stored) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) return;
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != TransactionSynchronization.STATUS_COMMITTED) {
                    deletionService.enqueueAfterRollback(stored.storageProvider(), stored.storageKey());
                }
            }
        });
    }

    @Transactional
    public void deleteUnused(CommunityActor actor, UUID attachmentId) {
        CommunityPostAttachment attachment = attachmentRepository.findWithRelationsById(attachmentId)
            .orElseThrow(() -> notFound());
        authorizationPolicy.requireCanManage(actor, attachment.getUploader());
        if (attachment.getPost() != null) {
            throw new CommunityApiException(
                HttpStatus.CONFLICT,
                "COMMUNITY_ATTACHMENT_IN_USE",
                "게시글에 연결된 이미지는 직접 삭제할 수 없습니다."
            );
        }
        enqueueDeletion(attachment);
        attachmentRepository.delete(attachment);
    }

    @Transactional(readOnly = true)
    public StoredCommunityImageContent content(UUID attachmentId) {
        CommunityPostAttachment attachment = attachmentRepository.findWithRelationsById(attachmentId)
            .orElseThrow(() -> notFound());
        if (attachment.getPost() != null && attachment.getPost().isDeleted()) throw notFound();
        return storage.load(
            attachment.getStorageProvider(), attachment.getStorageKey(),
            attachment.getContentType(), attachment.getFileSizeBytes()
        );
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void attachToPost(CommunityPost post, CommunityActor actor, List<UUID> attachmentIds) {
        List<UUID> ids = attachmentIds == null ? List.of() : List.copyOf(attachmentIds);
        if (ids.size() > 5) {
            throw new CommunityApiException(
                HttpStatus.BAD_REQUEST,
                "COMMUNITY_ATTACHMENT_COUNT_EXCEEDED",
                "게시글에는 이미지를 최대 5개까지 첨부할 수 있습니다."
            );
        }
        if (new HashSet<>(ids).size() != ids.size()) {
            throw new CommunityApiException(
                HttpStatus.BAD_REQUEST,
                "COMMUNITY_ATTACHMENT_DUPLICATED",
                "같은 이미지를 중복해서 첨부할 수 없습니다."
            );
        }
        Map<UUID, CommunityPostAttachment> lockedById = new HashMap<>();
        ids.stream().sorted(Comparator.naturalOrder()).forEach(id -> lockedById.put(
            id,
            attachmentRepository.findLockedWithRelationsById(id).orElseThrow(this::notFound)
        ));

        List<CommunityPostAttachment> attachments = new ArrayList<>(ids.size());
        long totalImageBytes = 0L;
        for (int index = 0; index < ids.size(); index++) {
            CommunityPostAttachment attachment = lockedById.get(ids.get(index));
            boolean alreadyAttachedToThisPost = attachment.getPost() != null
                && post.getId().equals(attachment.getPost().getId());
            if (!alreadyAttachedToThisPost && !actor.userId().equals(attachment.getUploader().getId())) {
                throw new CommunityApiException(HttpStatus.FORBIDDEN, "COMMUNITY_FORBIDDEN", "본인이 업로드한 이미지만 첨부할 수 있습니다.");
            }
            if (attachment.getPost() != null && !post.getId().equals(attachment.getPost().getId())) {
                throw new CommunityApiException(
                    HttpStatus.CONFLICT,
                    "COMMUNITY_ATTACHMENT_IN_USE",
                    "이미 사용 중인 첨부 파일입니다."
                );
            }
            if (attachment.getFileSizeBytes() > maxTotalImageBytes - totalImageBytes) {
                throw new CommunityApiException(
                    HttpStatus.CONTENT_TOO_LARGE,
                    "COMMUNITY_ATTACHMENT_TOTAL_SIZE_EXCEEDED",
                    "첨부 이미지의 전체 용량은 10MB 이하여야 합니다."
                );
            }
            totalImageBytes += attachment.getFileSizeBytes();
            attachments.add(attachment);
        }
        for (int index = 0; index < attachments.size(); index++) {
            CommunityPostAttachment attachment = attachments.get(index);
            attachment.attachTo(post, index);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void replacePostAttachments(CommunityPost post, CommunityActor actor, List<UUID> attachmentIds) {
        if (attachmentIds == null) return;
        Set<UUID> requested = new HashSet<>(attachmentIds);
        List<CommunityPostAttachment> current = attachmentRepository.findAllByPostIdOrderBySortOrderAsc(post.getId());
        for (CommunityPostAttachment attachment : current) {
            if (!requested.contains(attachment.getId())) {
                enqueueDeletion(attachment);
                attachmentRepository.delete(attachment);
            }
        }
        attachToPost(post, actor, attachmentIds);
    }

    @Scheduled(
        cron = "${app.community.attachment-storage.cleanup-cron:0 0 4 * * *}",
        zone = "${app.community.attachment-storage.cleanup-zone:Asia/Seoul}"
    )
    @SchedulerLock(
        name = "weasel:api:community-unused-attachment-cleanup",
        lockAtMostFor = "30m",
        lockAtLeastFor = "5m"
    )
    @Transactional
    public void cleanupUnused() {
        Instant cutoff = Instant.now().minus(Duration.ofHours(24));
        List<CommunityPostAttachment> unused = new ArrayList<>(
            attachmentRepository.findAllByPostIsNullAndCreatedAtBeforeOrderByCreatedAtAsc(
                cutoff,
                PageRequest.of(0, cleanupBatchSize)
            )
        );
        unused.forEach(this::enqueueDeletion);
        attachmentRepository.deleteAll(unused);
    }

    public static String contentUrl(UUID id) { return CONTENT_PATH.formatted(id); }

    private CommunityAttachmentUploadResponse uploadResponse(CommunityPostAttachment attachment) {
        return new CommunityAttachmentUploadResponse(
            attachment.getId().toString(), attachment.getOriginalFileName(), contentUrl(attachment.getId()),
            attachment.getContentType(), attachment.getFileSizeBytes(), attachment.getSortOrder()
        );
    }

    private void enqueueDeletion(CommunityPostAttachment attachment) {
        deletionService.enqueue(attachment.getStorageProvider(), attachment.getStorageKey());
    }

    private CommunityApiException notFound() {
        return new CommunityApiException(HttpStatus.NOT_FOUND, "COMMUNITY_ATTACHMENT_NOT_FOUND", "첨부 파일을 찾을 수 없습니다.");
    }
}
