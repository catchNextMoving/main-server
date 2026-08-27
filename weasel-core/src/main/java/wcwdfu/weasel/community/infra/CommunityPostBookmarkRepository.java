package wcwdfu.weasel.community.infra;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.community.domain.CommunityPostBookmark;

public interface CommunityPostBookmarkRepository extends JpaRepository<CommunityPostBookmark, Long> {

    Optional<CommunityPostBookmark> findByPostIdAndUserId(Long postId, Long userId);

    List<CommunityPostBookmark> findAllByPostIdInAndUserId(Collection<Long> postIds, Long userId);

    @Modifying
    @Query(value = """
        insert into community_post_bookmark (post_id, user_id, created_at)
        values (:postId, :userId, current_timestamp)
        on conflict (post_id, user_id) do nothing
        """, nativeQuery = true)
    int insertIgnore(@Param("postId") Long postId, @Param("userId") Long userId);
}
