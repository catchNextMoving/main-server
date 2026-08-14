package wcwdfu.weasel.community.infra;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.community.domain.CommunityComment;

public interface CommunityCommentRepository extends JpaRepository<CommunityComment, Long> {

    @EntityGraph(attributePaths = {"author", "parentComment"})
    List<CommunityComment> findAllByPostIdOrderByCreatedAtAscIdAsc(Long postId);

    @EntityGraph(attributePaths = {"author", "parentComment", "post"})
    Optional<CommunityComment> findWithAuthorById(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @EntityGraph(attributePaths = {"author", "parentComment", "post"})
    @Query("select comment from CommunityComment comment where comment.id = :id")
    Optional<CommunityComment> findByIdForUpdate(@Param("id") Long id);
}
