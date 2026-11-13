package wcwdfu.weasel.community.service

import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTask
import wcwdfu.weasel.community.infra.CommunityAttachmentDeletionTaskRepository
import wcwdfu.weasel.community.storage.CommunityAttachmentStorage
import java.time.Duration
import java.time.Instant

@Service
class CommunityAttachmentDeletionWorker(
    private val taskRepository: CommunityAttachmentDeletionTaskRepository,
    private val storage: CommunityAttachmentStorage
) {
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun deleteNow(taskId: Long?) {
        val task = taskRepository.findByIdForUpdate(taskId).orElse(null)
        if (task == null || !task.isPending) return
        try {
            storage.delete(task.storageProvider, task.storageKey!!)
            taskRepository.delete(task)
        } catch (exception: RuntimeException) {
            markFailure(task, exception, "Community attachment deletion failed.")
        }
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun enqueueAfterRollback(storageProvider: String?, storageKey: String?) {
        val task: CommunityAttachmentDeletionTask = taskRepository.saveAndFlush<CommunityAttachmentDeletionTask>(
            CommunityAttachmentDeletionTask(storageProvider, storageKey)
        )
        deleteNowInCurrentTransaction(task)
    }

    private fun deleteNowInCurrentTransaction(task: CommunityAttachmentDeletionTask) {
        try {
            storage.delete(task.storageProvider, task.storageKey!!)
            taskRepository.delete(task)
        } catch (exception: RuntimeException) {
            markFailure(task, exception, "Community attachment rollback cleanup failed.")
        }
    }

    private fun markFailure(
        task: CommunityAttachmentDeletionTask,
        exception: RuntimeException,
        message: String?
    ) {
        val failedAt = Instant.now()
        val retryScheduled = task.markFailure(
            exception.message,
            failedAt,
            failedAt.plus(RETRY_DELAY),
            MAX_ATTEMPTS
        )
        if (retryScheduled) {
            log.warn(
                "{} taskId={}, storageKey={}, attempt={}, retryIn={}",
                message,
                task.id,
                task.storageKey,
                task.attempts,
                RETRY_DELAY,
                exception
            )
            return
        }
        log.error(
            "{} Task moved to DEAD. taskId={}, storageKey={}, attempts={}",
            message,
            task.id,
            task.storageKey,
            task.attempts,
            exception
        )
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(CommunityAttachmentDeletionWorker::class.java)
        private const val MAX_ATTEMPTS = 3
        private val RETRY_DELAY: Duration = Duration.ofMinutes(1)
    }
}
