package wcwdfu.weasel.chat.infra;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import wcwdfu.weasel.chat.domain.ChatAttachment;

public interface ChatAttachmentRepository extends JpaRepository<ChatAttachment, Long> {

    List<ChatAttachment> findByMessageIdInOrderByIdAsc(Collection<Long> messageIds);

    List<ChatAttachment> findByMessageThreadIdOrderByIdAsc(Long threadId);

    Optional<ChatAttachment> findByIdAndMessageThreadUserAccountId(Long id, Long userId);
}
