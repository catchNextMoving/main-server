package wcwdfu.weasel.community.service

import kotlin.math.max
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import org.springframework.beans.factory.annotation.Value
import org.springframework.data.domain.PageRequest
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTask
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTaskStatus
import wcwdfu.weasel.community.infra.CommunityAttachmentDeletionTaskRepository
import java.time.Instant

@Service
class CommunityAttachmentDeletionService(
    private val taskRepository: CommunityAttachmentDeletionTaskRepository,
    private val worker: CommunityAttachmentDeletionWorker,
    @Value("\${app.community.attachment-storage.deletion-retry-batch-size:100}") retryBatchSize: Int
) {
    private val retryBatchSize: Int

    init { this.retryBatchSize = max(1, retryBatchSize) }

    @Transactional(propagation = Propagation.MANDATORY)
    fun enqueue(storageProvider: String?, storageKey: String?) {
        val task: CommunityAttachmentDeletionTask = taskRepository.save<CommunityAttachmentDeletionTask>(
            CommunityAttachmentDeletionTask(storageProvider, storageKey)
        )
        runAfterCommit(Runnable { worker.deleteNow(task.id) })
    }

    fun enqueueAfterRollback(storageProvider: String?, storageKey: String?) {
        worker.enqueueAfterRollback(storageProvider, storageKey)
    }

    @Scheduled(fixedDelayString = "\${app.community.attachment-storage.deletion-retry-interval-millis:60000}")
    @SchedulerLock(
        name = "weasel:api:community-attachment-deletion-retry",
        lockAtMostFor = "10m",
        lockAtLeastFor = "55s"
    )
    fun retryPending() {
        val taskIds = taskRepository.findReadyIds(
            CommunityAttachmentDeletionTaskStatus.PENDING,
            Instant.now(),
            PageRequest.of(0, retryBatchSize)
        )
        taskIds.forEach({ taskId: Long -> worker.deleteNow(taskId) })
    }

    private fun runAfterCommit(action: Runnable) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run()
            return
        }
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCommit() { action.run() }
        })
    }
}
