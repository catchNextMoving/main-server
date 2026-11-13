package wcwdfu.weasel.chat.infra

import java.util.Optional

import org.springframework.data.domain.Pageable
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.chat.domain.ChatThreadStatus
import java.time.Instant

interface ChatThreadRepository : JpaRepository<ChatThread, Long> {
    // Match the epoch-second precision exposed by the pagination cursor.
    @Query(
        """select thread
from ChatThread thread
where thread.userAccount.id = :userId
    and thread.status <> :deletedStatus
order by truncate(thread.lastMessageAt, second) desc, thread.id desc"""
    )
    fun findVisibleThreadsFirstPage(
        @Param("userId") userId: Long?,
        @Param("deletedStatus") deletedStatus: ChatThreadStatus?,
        pageable: Pageable?
    ): MutableList<ChatThread>

    @Query(
        """select thread
from ChatThread thread
where thread.userAccount.id = :userId
    and thread.status <> :deletedStatus
    and (
        truncate(thread.lastMessageAt, second) < :beforeLastMessageAt
        or (
            truncate(thread.lastMessageAt, second) = :beforeLastMessageAt
            and thread.id < :beforeThreadId
        )
    )
order by truncate(thread.lastMessageAt, second) desc, thread.id desc"""
    )
    fun findVisibleThreadsBefore(
        @Param("userId") userId: Long?,
        @Param("deletedStatus") deletedStatus: ChatThreadStatus?,
        @Param("beforeLastMessageAt") beforeLastMessageAt: Instant?,
        @Param("beforeThreadId") beforeThreadId: Long?,
        pageable: Pageable?
    ): MutableList<ChatThread>

    fun findByIdAndUserAccountIdAndStatusNot(
        id: Long?,
        userId: Long?,
        status: ChatThreadStatus?
    ): Optional<ChatThread>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""select thread from ChatThread thread
        where thread.id = :id and thread.userAccount.id = :userId and thread.status <> :deletedStatus""")
    fun findOwnedForUpdate(
        @Param("id") id: Long,
        @Param("userId") userId: Long?,
        @Param("deletedStatus") deletedStatus: ChatThreadStatus
    ): Optional<ChatThread>

    @Modifying(flushAutomatically = true)
    @Query("""update ChatThread thread set thread.status = :deletedStatus, thread.updatedAt = :updatedAt
        where thread.id = :id and thread.status <> :deletedStatus""")
    fun markDeleted(
        @Param("id") id: Long,
        @Param("deletedStatus") deletedStatus: ChatThreadStatus,
        @Param("updatedAt") updatedAt: Instant
    ): Int

    @Query(value = "select id from chat_thread where id = :id for update", nativeQuery = true)
    fun lockById(@Param("id") id: Long): Long?

    @Modifying(flushAutomatically = true)
    @Query("""update ChatThread thread
        set thread.lastMessagePreview = :preview, thread.lastMessageAt = :messageCreatedAt, thread.updatedAt = :updatedAt
        where thread.id = :threadId and thread.status <> :deletedStatus
          and not exists (select message.id from ChatMessage message
              where message.thread.id = :threadId and message.id > :messageId)""")
    fun updateLatestMessagePreview(
        @Param("threadId") threadId: Long,
        @Param("messageId") messageId: Long,
        @Param("preview") preview: String?,
        @Param("messageCreatedAt") messageCreatedAt: Instant,
        @Param("updatedAt") updatedAt: Instant,
        @Param("deletedStatus") deletedStatus: ChatThreadStatus
    ): Int

    fun countByUserAccountIdAndStatusNot(userId: Long?, status: ChatThreadStatus?): Long
}
