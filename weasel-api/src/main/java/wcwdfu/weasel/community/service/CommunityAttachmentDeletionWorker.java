package wcwdfu.weasel.community.service;

import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTask;
import wcwdfu.weasel.community.infra.CommunityAttachmentDeletionTaskRepository;
import wcwdfu.weasel.community.storage.CommunityAttachmentStorage;

@Service
public class CommunityAttachmentDeletionWorker {
    private static final Logger log = LoggerFactory.getLogger(CommunityAttachmentDeletionWorker.class);
    private static final Duration MAX_RETRY_DELAY = Duration.ofHours(24);

    private final CommunityAttachmentDeletionTaskRepository taskRepository;
    private final CommunityAttachmentStorage storage;

    public CommunityAttachmentDeletionWorker(
        CommunityAttachmentDeletionTaskRepository taskRepository,
        CommunityAttachmentStorage storage
    ) {
        this.taskRepository = taskRepository;
        this.storage = storage;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void deleteNow(Long taskId) {
        CommunityAttachmentDeletionTask task = taskRepository.findByIdForUpdate(taskId).orElse(null);
        if (task == null) return;
        try {
            storage.delete(task.getStorageProvider(), task.getStorageKey());
            taskRepository.delete(task);
        } catch (RuntimeException exception) {
            Duration delay = retryDelay(task.getAttempts());
            task.markFailure(exception.getMessage(), Instant.now().plus(delay));
            log.warn(
                "Community attachment deletion failed. taskId={}, storageKey={}, retryIn={}",
                taskId,
                task.getStorageKey(),
                delay,
                exception
            );
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void enqueueAfterRollback(String storageProvider, String storageKey) {
        CommunityAttachmentDeletionTask task = taskRepository.saveAndFlush(
            new CommunityAttachmentDeletionTask(storageProvider, storageKey)
        );
        deleteNowInCurrentTransaction(task);
    }

    private void deleteNowInCurrentTransaction(CommunityAttachmentDeletionTask task) {
        try {
            storage.delete(task.getStorageProvider(), task.getStorageKey());
            taskRepository.delete(task);
        } catch (RuntimeException exception) {
            Duration delay = retryDelay(task.getAttempts());
            task.markFailure(exception.getMessage(), Instant.now().plus(delay));
            log.warn(
                "Community attachment rollback cleanup failed. taskId={}, storageKey={}, retryIn={}",
                task.getId(),
                task.getStorageKey(),
                delay,
                exception
            );
        }
    }

    private Duration retryDelay(int attempts) {
        long minutes = 1L << Math.min(attempts, 10);
        Duration calculated = Duration.ofMinutes(minutes);
        return calculated.compareTo(MAX_RETRY_DELAY) > 0 ? MAX_RETRY_DELAY : calculated;
    }
}
