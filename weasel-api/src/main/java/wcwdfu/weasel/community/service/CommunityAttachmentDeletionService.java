package wcwdfu.weasel.community.service;

import java.time.Instant;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTask;
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTaskStatus;
import wcwdfu.weasel.community.infra.CommunityAttachmentDeletionTaskRepository;

@Service
public class CommunityAttachmentDeletionService {
    private final CommunityAttachmentDeletionTaskRepository taskRepository;
    private final CommunityAttachmentDeletionWorker worker;
    private final int retryBatchSize;

    public CommunityAttachmentDeletionService(
        CommunityAttachmentDeletionTaskRepository taskRepository,
        CommunityAttachmentDeletionWorker worker,
        @Value("${app.community.attachment-storage.deletion-retry-batch-size:100}") int retryBatchSize
    ) {
        this.taskRepository = taskRepository;
        this.worker = worker;
        this.retryBatchSize = Math.max(1, retryBatchSize);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(String storageProvider, String storageKey) {
        CommunityAttachmentDeletionTask task = taskRepository.save(
            new CommunityAttachmentDeletionTask(storageProvider, storageKey)
        );
        runAfterCommit(() -> worker.deleteNow(task.getId()));
    }

    public void enqueueAfterRollback(String storageProvider, String storageKey) {
        worker.enqueueAfterRollback(storageProvider, storageKey);
    }

    @Scheduled(fixedDelayString = "${app.community.attachment-storage.deletion-retry-interval-millis:60000}")
    @SchedulerLock(
        name = "weasel:api:community-attachment-deletion-retry",
        lockAtMostFor = "10m",
        lockAtLeastFor = "55s"
    )
    public void retryPending() {
        List<Long> taskIds = taskRepository.findReadyIds(
            CommunityAttachmentDeletionTaskStatus.PENDING,
            Instant.now(),
            PageRequest.of(0, retryBatchSize)
        );
        taskIds.forEach(worker::deleteNow);
    }

    private void runAfterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
