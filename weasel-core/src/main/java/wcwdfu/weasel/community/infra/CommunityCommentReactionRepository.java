package wcwdfu.weasel.community.infra;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import wcwdfu.weasel.community.domain.CommunityCommentReaction;

public interface CommunityCommentReactionRepository extends JpaRepository<CommunityCommentReaction, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<CommunityCommentReaction> findForUpdateByCommentIdAndUserId(Long commentId, Long userId);

    List<CommunityCommentReaction> findAllByCommentIdInAndUserId(Collection<Long> commentIds, Long userId);
}
