package wcwdfu.weasel.community.infra

import java.util.Optional

import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTask
import wcwdfu.weasel.community.domain.CommunityAttachmentDeletionTaskStatus
import java.time.Instant
import java.util.*

interface CommunityAttachmentDeletionTaskRepository

    : JpaRepository<CommunityAttachmentDeletionTask, Long> {
    @Query(
        ("select task.id from CommunityAttachmentDeletionTask task "
                + "where task.status = :status and task.nextAttemptAt <= :now order by task.nextAttemptAt, task.id")
    )
    fun findReadyIds(
        @Param("status") status: CommunityAttachmentDeletionTaskStatus?,
        @Param("now") now: Instant?,
        pageable: Pageable?
    ): MutableList<Long>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select task from CommunityAttachmentDeletionTask task where task.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long?): Optional<CommunityAttachmentDeletionTask>
}
