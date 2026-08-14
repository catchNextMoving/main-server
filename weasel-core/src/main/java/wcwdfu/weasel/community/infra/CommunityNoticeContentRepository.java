package wcwdfu.weasel.community.infra;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.community.domain.CommunityNoticeContent;

public interface CommunityNoticeContentRepository extends JpaRepository<CommunityNoticeContent, Long> {
    List<CommunityNoticeContent> findAllByPostIdIn(Collection<Long> postIds);
    @Query("select content.post.id as postId, content.locale as locale, content.title as title, "
        + "content.contentText as contentText from CommunityNoticeContent content "
        + "where content.post.id in :postIds")
    List<CommunityNoticeSummaryProjection> findSummariesByPostIdIn(@Param("postIds") Collection<Long> postIds);
    void deleteAllByPostId(Long postId);
}
