package wcwdfu.weasel.community.infra;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.community.domain.CommunityComment;
import wcwdfu.weasel.community.domain.CommunityReactionType;

public interface CommunityCommentRepository extends JpaRepository<CommunityComment, Long> {

    @EntityGraph(attributePaths = {"author", "parentComment"})
    List<CommunityComment> findAllByPostIdOrderByCreatedAtAscIdAsc(Long postId);

    @EntityGraph(attributePaths = {"author", "parentComment", "post"})
    @Query("""
        select comment
        from CommunityComment comment
        where comment.author.id = :userId
        order by comment.createdAt desc, comment.id desc
        """)
    Page<CommunityComment> findAuthoredComments(@Param("userId") Long userId, Pageable pageable);

    @EntityGraph(attributePaths = {"author", "parentComment", "post"})
    @Query("""
        select reaction.comment
        from CommunityCommentReaction reaction
        where reaction.user.id = :userId
          and reaction.reactionType = :reactionType
        order by reaction.updatedAt desc, reaction.id desc
        """)
    Page<CommunityComment> findReactedComments(
        @Param("userId") Long userId,
        @Param("reactionType") CommunityReactionType reactionType,
        Pageable pageable
    );

    @EntityGraph(attributePaths = {"author", "parentComment", "post"})
    Optional<CommunityComment> findWithAuthorById(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = {"author", "parentComment", "post"})
    @Query("select comment from CommunityComment comment where comment.id = :id")
    Optional<CommunityComment> findByIdForUpdate(@Param("id") Long id);
}
