package wcwdfu.weasel.community.infra

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.community.domain.CommunityNoticeContent

interface CommunityNoticeContentRepository : JpaRepository<CommunityNoticeContent, Long> {
    fun findAllByPostIdIn(postIds: MutableCollection<Long>?): MutableList<CommunityNoticeContent>

    @Query(
        ("select content.post.id as postId, content.locale as locale, content.title as title, "
                + "content.contentText as contentText from CommunityNoticeContent content "
                + "where content.post.id in :postIds")
    )
    fun findSummariesByPostIdIn(@Param("postIds") postIds: MutableCollection<Long>?): MutableList<CommunityNoticeSummaryProjection>
    fun deleteAllByPostId(postId: Long?)
}
