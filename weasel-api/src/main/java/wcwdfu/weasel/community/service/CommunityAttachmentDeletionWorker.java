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
    private static final int MAX_ATTEMPTS = 3;
    private static final Duration RETRY_DELAY = Duration.ofMinutes(1);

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
        if (task == null || !task.isPending()) return;
        try {
            storage.delete(task.getStorageProvider(), task.getStorageKey());
            taskRepository.delete(task);
        } catch (RuntimeException exception) {
            markFailure(task, exception, "Community attachment deletion failed.");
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
            markFailure(task, exception, "Community attachment rollback cleanup failed.");
        }
    }

    private void markFailure(
        CommunityAttachmentDeletionTask task,
        RuntimeException exception,
        String message
    ) {
        Instant failedAt = Instant.now();
        boolean retryScheduled = task.markFailure(
            exception.getMessage(),
            failedAt,
            failedAt.plus(RETRY_DELAY),
            MAX_ATTEMPTS
        );
        if (retryScheduled) {
            log.warn(
                "{} taskId={}, storageKey={}, attempt={}, retryIn={}",
                message,
                task.getId(),
                task.getStorageKey(),
                task.getAttempts(),
                RETRY_DELAY,
                exception
            );
            return;
        }
        log.error(
            "{} Task moved to DEAD. taskId={}, storageKey={}, attempts={}",
            message,
            task.getId(),
            task.getStorageKey(),
            task.getAttempts(),
            exception
        );
    }
}
