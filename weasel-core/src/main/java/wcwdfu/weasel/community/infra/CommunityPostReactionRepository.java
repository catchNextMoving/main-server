package wcwdfu.weasel.community.infra;

import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import wcwdfu.weasel.community.domain.CommunityPostReaction;

public interface CommunityPostReactionRepository extends JpaRepository<CommunityPostReaction, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<CommunityPostReaction> findForUpdateByPostIdAndUserId(Long postId, Long userId);

    List<CommunityPostReaction> findAllByPostIdInAndUserId(Collection<Long> postIds, Long userId);
}
