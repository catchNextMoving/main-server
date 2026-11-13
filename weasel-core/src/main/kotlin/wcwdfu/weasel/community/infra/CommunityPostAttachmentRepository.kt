package wcwdfu.weasel.community.infra

import java.util.Optional
import java.util.UUID

import jakarta.persistence.LockModeType
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.community.domain.CommunityPostAttachment
import java.time.Instant
import java.util.*

interface CommunityPostAttachmentRepository : JpaRepository<CommunityPostAttachment, UUID> {
    fun findAllByPostIdInOrderBySortOrderAsc(postIds: MutableCollection<Long>?): MutableList<CommunityPostAttachment>
    fun findAllByPostIdOrderBySortOrderAsc(postId: Long?): MutableList<CommunityPostAttachment>

    @Query(
        """select attachment.post.id as postId, count(attachment.id) as attachmentCount
from CommunityPostAttachment attachment
where attachment.post.id in :postIds
group by attachment.post.id"""
    )
    fun countByPostIdIn(@Param("postIds") postIds: MutableCollection<Long>?): MutableList<CommunityPostAttachmentCountProjection>

    @EntityGraph(attributePaths = ["post", "uploader"])
    fun findWithRelationsById(id: UUID?): Optional<CommunityPostAttachment>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = ["post", "uploader"])
    fun findLockedWithRelationsById(id: UUID?): Optional<CommunityPostAttachment>

    fun findAllByPostIsNullAndCreatedAtBeforeOrderByCreatedAtAsc(
        cutoff: Instant?,
        pageable: Pageable?
    ): MutableList<CommunityPostAttachment>
}
