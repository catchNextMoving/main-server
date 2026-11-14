package wcwdfu.weasel.community.infra

import java.util.Optional
import org.springframework.data.jpa.repository.EntityGraph
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

import jakarta.persistence.LockModeType
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.*
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.community.domain.CommunityCategory
import wcwdfu.weasel.community.domain.CommunityPost
import wcwdfu.weasel.community.domain.CommunityReactionType
import java.util.*

interface CommunityPostRepository : JpaRepository<CommunityPost, Long> {
    fun <T : Any> findByCategoryAndDeletedAtIsNull(
        category: CommunityCategory?,
        pageable: Pageable?,
        projectionType: Class<T>
    ): Page<T>

    @Query(
        """select post
from CommunityPost post
where post.author.id = :userId
order by post.createdAt desc, post.id desc"""
    )
    fun findAuthoredSummaries(
        @Param("userId") userId: Long?,
        pageable: Pageable?
    ): Page<CommunityPostSummaryProjection>

    @Query(
        """select reaction.post
from CommunityPostReaction reaction
where reaction.user.id = :userId
  and reaction.reactionType = :reactionType
order by reaction.updatedAt desc, reaction.id desc"""
    )
    fun findReactedSummaries(
        @Param("userId") userId: Long?,
        @Param("reactionType") reactionType: CommunityReactionType?,
        pageable: Pageable?
    ): Page<CommunityPostSummaryProjection>

    @Query(
        """select bookmark.post
from CommunityPostBookmark bookmark
where bookmark.user.id = :userId
order by bookmark.createdAt desc, bookmark.id desc"""
    )
    fun findBookmarkedSummaries(
        @Param("userId") userId: Long?,
        pageable: Pageable?
    ): Page<CommunityPostSummaryProjection>

    @EntityGraph(attributePaths = ["author"])
    fun findByIdAndDeletedAtIsNull(id: Long?): Optional<CommunityPost>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = ["author"])
    @Query("select post from CommunityPost post where post.id = :id and post.deletedAt is null")
    fun findActiveByIdForUpdate(@Param("id") id: Long?): Optional<CommunityPost>

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
        ("update CommunityPost post set post.viewCount = post.viewCount + 1, "
                + "post.version = post.version + 1 where post.id = :id and post.deletedAt is null")
    )
    fun incrementViewCount(@Param("id") id: Long?): Int
}
