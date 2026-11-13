package wcwdfu.weasel.community.service

import java.util.Optional

import org.assertj.core.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.test.util.ReflectionTestUtils
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTask
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTaskStatus
import wcwdfu.weasel.community.infra.CommunityAttachmentDeletionTaskRepository
import wcwdfu.weasel.community.storage.CommunityAttachmentStorage
import wcwdfu.weasel.community.storage.CommunityStorageException
import java.time.Instant
import java.util.*

class CommunityAttachmentDeletionWorkerTest {
    private val taskRepository: CommunityAttachmentDeletionTaskRepository =
        Mockito.mock<CommunityAttachmentDeletionTaskRepository>(CommunityAttachmentDeletionTaskRepository::class.java)
    private val storage: CommunityAttachmentStorage? =
        Mockito.mock<CommunityAttachmentStorage>(CommunityAttachmentStorage::class.java)
    private val worker = CommunityAttachmentDeletionWorker(taskRepository, storage!!)

    @Test
    fun successfulDeletionRemovesRetryTask() {
        val task = task(1L)
        org.mockito.kotlin.whenever(taskRepository.findByIdForUpdate(1L))
            .thenReturn(Optional.of<CommunityAttachmentDeletionTask>(task))

        worker.deleteNow(1L)

        Mockito.verify<CommunityAttachmentStorage>(storage).delete("LOCAL", "community/image.png")
        Mockito.verify<CommunityAttachmentDeletionTaskRepository>(taskRepository).delete(task)
    }

    @Test
    fun failedDeletionKeepsTaskAndSchedulesRetry() {
        val task = task(1L)
        val before = Instant.now()
        org.mockito.kotlin.whenever(taskRepository.findByIdForUpdate(1L))
            .thenReturn(Optional.of<CommunityAttachmentDeletionTask>(task))
        Mockito.doThrow(CommunityStorageException("disk is locked"))
            .`when`<CommunityAttachmentStorage?>(storage).delete("LOCAL", "community/image.png")

        worker.deleteNow(1L)

        Mockito.verify<CommunityAttachmentDeletionTaskRepository>(taskRepository, Mockito.never()).delete(task)
        Assertions.assertThat(task.attempts).isEqualTo(1)
        Assertions.assertThat(task.lastError).isEqualTo("disk is locked")
        Assertions.assertThat(task.nextAttemptAt).isAfter(before)
        Assertions.assertThat<CommunityAttachmentDeletionTaskStatus?>(task.status)
            .isEqualTo(CommunityAttachmentDeletionTaskStatus.PENDING)
        Assertions.assertThat(task.deadAt).isNull()
    }

    @Test
    fun thirdFailureMovesTaskToDeadWithoutFurtherRetry() {
        val task = task(1L)
        org.mockito.kotlin.whenever(taskRepository.findByIdForUpdate(1L))
            .thenReturn(Optional.of<CommunityAttachmentDeletionTask>(task))
        Mockito.doThrow(CommunityStorageException("permission denied"))
            .`when`<CommunityAttachmentStorage?>(storage).delete("LOCAL", "community/image.png")

        worker.deleteNow(1L)
        worker.deleteNow(1L)
        worker.deleteNow(1L)
        worker.deleteNow(1L)

        Mockito.verify<CommunityAttachmentStorage>(storage, Mockito.times(3)).delete("LOCAL", "community/image.png")
        Mockito.verify<CommunityAttachmentDeletionTaskRepository>(taskRepository, Mockito.never()).delete(task)
        Assertions.assertThat(task.attempts).isEqualTo(3)
        Assertions.assertThat<CommunityAttachmentDeletionTaskStatus?>(task.status)
            .isEqualTo(CommunityAttachmentDeletionTaskStatus.DEAD)
        Assertions.assertThat(task.deadAt).isNotNull()
    }

    private fun task(id: Long?): CommunityAttachmentDeletionTask {
        val task = CommunityAttachmentDeletionTask(
            "LOCAL",
            "community/image.png"
        )
        ReflectionTestUtils.setField(task, "id", id)
        return task
    }
}
