package wcwdfu.weasel.community.infra;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.community.domain.CommunityCategory;
import wcwdfu.weasel.community.domain.CommunityPost;
import wcwdfu.weasel.community.domain.CommunityReactionType;

public interface CommunityPostRepository extends JpaRepository<CommunityPost, Long> {

    <T> Page<T> findByCategoryAndDeletedAtIsNull(
        CommunityCategory category,
        Pageable pageable,
        Class<T> projectionType
    );

    @Query("""
        select post
        from CommunityPost post
        where post.author.id = :userId
        order by post.createdAt desc, post.id desc
        """)
    Page<CommunityPostSummaryProjection> findAuthoredSummaries(
        @Param("userId") Long userId,
        Pageable pageable
    );

    @Query("""
        select reaction.post
        from CommunityPostReaction reaction
        where reaction.user.id = :userId
          and reaction.reactionType = :reactionType
        order by reaction.updatedAt desc, reaction.id desc
        """)
    Page<CommunityPostSummaryProjection> findReactedSummaries(
        @Param("userId") Long userId,
        @Param("reactionType") CommunityReactionType reactionType,
        Pageable pageable
    );

    @Query("""
        select bookmark.post
        from CommunityPostBookmark bookmark
        where bookmark.user.id = :userId
        order by bookmark.createdAt desc, bookmark.id desc
        """)
    Page<CommunityPostSummaryProjection> findBookmarkedSummaries(
        @Param("userId") Long userId,
        Pageable pageable
    );

    @EntityGraph(attributePaths = "author")
    Optional<CommunityPost> findByIdAndDeletedAtIsNull(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = "author")
    @Query("select post from CommunityPost post where post.id = :id and post.deletedAt is null")
    Optional<CommunityPost> findActiveByIdForUpdate(@Param("id") Long id);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update CommunityPost post set post.viewCount = post.viewCount + 1, "
        + "post.version = post.version + 1 where post.id = :id and post.deletedAt is null")
    int incrementViewCount(@Param("id") Long id);
}
