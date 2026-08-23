package wcwdfu.weasel.community.infra;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTask;
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTaskStatus;

public interface CommunityAttachmentDeletionTaskRepository
    extends JpaRepository<CommunityAttachmentDeletionTask, Long> {

    @Query("select task.id from CommunityAttachmentDeletionTask task "
        + "where task.status = :status and task.nextAttemptAt <= :now order by task.nextAttemptAt, task.id")
    List<Long> findReadyIds(
        @Param("status") CommunityAttachmentDeletionTaskStatus status,
        @Param("now") Instant now,
        Pageable pageable
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select task from CommunityAttachmentDeletionTask task where task.id = :id")
    Optional<CommunityAttachmentDeletionTask> findByIdForUpdate(@Param("id") Long id);
}
