package wcwdfu.weasel.chat.infra;

import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.chat.domain.ChatMessage;
import wcwdfu.weasel.chat.domain.ChatMessageRole;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, Long> {

    @Query("""
        select message
        from ChatMessage message
        where message.thread.id = :threadId
        order by message.id desc
        """)
    List<ChatMessage> findMessageFirstPage(
        @Param("threadId") Long threadId,
        Pageable pageable
    );

    @Query("""
        select message
        from ChatMessage message
        where message.thread.id = :threadId
            and message.id < :beforeMessageId
        order by message.id desc
        """)
    List<ChatMessage> findMessagePageBefore(
        @Param("threadId") Long threadId,
        @Param("beforeMessageId") Long beforeMessageId,
        Pageable pageable
    );

    long countByThreadIdAndRole(Long threadId, ChatMessageRole role);

    long countByThreadIdAndRoleAndIdLessThan(Long threadId, ChatMessageRole role, Long id);

    long countByThreadIdAndRoleAndIdLessThanEqual(Long threadId, ChatMessageRole role, Long id);
}
