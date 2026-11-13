package wcwdfu.weasel.community.infra

import java.util.Optional

import jakarta.persistence.LockModeType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.community.domain.CommunityComment
import wcwdfu.weasel.community.domain.CommunityReactionType
import java.util.*

interface CommunityCommentRepository : JpaRepository<CommunityComment, Long> {
    @EntityGraph(attributePaths = ["author", "parentComment"])
    fun findAllByPostIdOrderByCreatedAtAscIdAsc(postId: Long?): MutableList<CommunityComment>

    @EntityGraph(attributePaths = ["author", "parentComment", "post"])
    @Query(
        """select comment
from CommunityComment comment
where comment.author.id = :userId
order by comment.createdAt desc, comment.id desc"""
    )
    fun findAuthoredComments(@Param("userId") userId: Long?, pageable: Pageable?): Page<CommunityComment>

    @EntityGraph(attributePaths = ["author", "parentComment", "post"])
    @Query(
        """select reaction.comment
from CommunityCommentReaction reaction
where reaction.user.id = :userId
  and reaction.reactionType = :reactionType
order by reaction.updatedAt desc, reaction.id desc"""
    )
    fun findReactedComments(
        @Param("userId") userId: Long?,
        @Param("reactionType") reactionType: CommunityReactionType?,
        pageable: Pageable?
    ): Page<CommunityComment>

    @Query("select comment.post.id from CommunityComment comment where comment.id = :id")
    fun findPostIdById(@Param("id") id: Long?): Optional<Long>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = ["author", "parentComment", "post"])
    @Query("select comment from CommunityComment comment where comment.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long?): Optional<CommunityComment>
}
