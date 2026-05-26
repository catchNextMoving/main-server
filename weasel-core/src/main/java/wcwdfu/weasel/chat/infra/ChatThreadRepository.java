package wcwdfu.weasel.chat.infra;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import wcwdfu.weasel.chat.domain.ChatThread;
import wcwdfu.weasel.chat.domain.ChatThreadStatus;

public interface ChatThreadRepository extends JpaRepository<ChatThread, Long> {

    @Query("""
        select thread
        from ChatThread thread
        where thread.userAccount.id = :userId
            and thread.status <> :deletedStatus
        order by thread.lastMessageAt desc, thread.id desc
        """)
    List<ChatThread> findVisibleThreadsFirstPage(
        @Param("userId") Long userId,
        @Param("deletedStatus") ChatThreadStatus deletedStatus,
        Pageable pageable
    );

    @Query("""
        select thread
        from ChatThread thread
        where thread.userAccount.id = :userId
            and thread.status <> :deletedStatus
            and (
                thread.lastMessageAt < :beforeLastMessageAt
                or (
                    thread.lastMessageAt = :beforeLastMessageAt
                    and thread.id < :beforeThreadId
                )
            )
        order by thread.lastMessageAt desc, thread.id desc
        """)
    List<ChatThread> findVisibleThreadsBefore(
        @Param("userId") Long userId,
        @Param("deletedStatus") ChatThreadStatus deletedStatus,
        @Param("beforeLastMessageAt") Instant beforeLastMessageAt,
        @Param("beforeThreadId") Long beforeThreadId,
        Pageable pageable
    );

    Optional<ChatThread> findByIdAndUserAccountIdAndStatusNot(
        Long id,
        Long userId,
        ChatThreadStatus status
    );

    long countByUserAccountIdAndStatusNot(Long userId, ChatThreadStatus status);
}
