package wcwdfu.weasel.community.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTask;
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTaskStatus;
import wcwdfu.weasel.community.infra.CommunityAttachmentDeletionTaskRepository;
import wcwdfu.weasel.community.storage.CommunityAttachmentStorage;
import wcwdfu.weasel.community.storage.CommunityStorageException;

class CommunityAttachmentDeletionWorkerTest {
    private final CommunityAttachmentDeletionTaskRepository taskRepository =
        mock(CommunityAttachmentDeletionTaskRepository.class);
    private final CommunityAttachmentStorage storage = mock(CommunityAttachmentStorage.class);
    private final CommunityAttachmentDeletionWorker worker =
        new CommunityAttachmentDeletionWorker(taskRepository, storage);

    @Test
    void successfulDeletionRemovesRetryTask() {
        CommunityAttachmentDeletionTask task = task(1L);
        when(taskRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(task));

        worker.deleteNow(1L);

        verify(storage).delete("LOCAL", "community/image.png");
        verify(taskRepository).delete(task);
    }

    @Test
    void failedDeletionKeepsTaskAndSchedulesRetry() {
        CommunityAttachmentDeletionTask task = task(1L);
        Instant before = Instant.now();
        when(taskRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(task));
        doThrow(new CommunityStorageException("disk is locked"))
            .when(storage).delete("LOCAL", "community/image.png");

        worker.deleteNow(1L);

        verify(taskRepository, never()).delete(task);
        assertThat(task.getAttempts()).isEqualTo(1);
        assertThat(task.getLastError()).isEqualTo("disk is locked");
        assertThat(task.getNextAttemptAt()).isAfter(before);
        assertThat(task.getStatus()).isEqualTo(CommunityAttachmentDeletionTaskStatus.PENDING);
        assertThat(task.getDeadAt()).isNull();
    }

    @Test
    void thirdFailureMovesTaskToDeadWithoutFurtherRetry() {
        CommunityAttachmentDeletionTask task = task(1L);
        when(taskRepository.findByIdForUpdate(1L)).thenReturn(Optional.of(task));
        doThrow(new CommunityStorageException("permission denied"))
            .when(storage).delete("LOCAL", "community/image.png");

        worker.deleteNow(1L);
        worker.deleteNow(1L);
        worker.deleteNow(1L);
        worker.deleteNow(1L);

        verify(storage, times(3)).delete("LOCAL", "community/image.png");
        verify(taskRepository, never()).delete(task);
        assertThat(task.getAttempts()).isEqualTo(3);
        assertThat(task.getStatus()).isEqualTo(CommunityAttachmentDeletionTaskStatus.DEAD);
        assertThat(task.getDeadAt()).isNotNull();
    }

    private CommunityAttachmentDeletionTask task(Long id) {
        CommunityAttachmentDeletionTask task = new CommunityAttachmentDeletionTask(
            "LOCAL",
            "community/image.png"
        );
        ReflectionTestUtils.setField(task, "id", id);
        return task;
    }
}
