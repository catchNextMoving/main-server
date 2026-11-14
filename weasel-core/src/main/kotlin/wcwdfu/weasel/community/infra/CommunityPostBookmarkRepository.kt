package wcwdfu.weasel.community.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.community.domain.CommunityPostBookmark
import java.util.*

interface CommunityPostBookmarkRepository : JpaRepository<CommunityPostBookmark, Long> {
    fun findByPostIdAndUserId(postId: Long?, userId: Long?): Optional<CommunityPostBookmark>

    fun findAllByPostIdInAndUserId(
        postIds: MutableCollection<Long>?,
        userId: Long?
    ): MutableList<CommunityPostBookmark>

    @Modifying
    @Query(
        value = """insert into community_post_bookmark (post_id, user_id, created_at)
values (:postId, :userId, current_timestamp)
on conflict (post_id, user_id) do nothing""", nativeQuery = true
    )
    fun insertIgnore(@Param("postId") postId: Long?, @Param("userId") userId: Long?): Int
}
