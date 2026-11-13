package wcwdfu.weasel.chat.infra

import java.util.Optional

import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.chat.domain.ChatThread
import wcwdfu.weasel.chat.domain.ChatThreadStatus
import java.time.Instant
import java.util.*

interface ChatThreadRepository : JpaRepository<ChatThread, Long> {
    @Query(
        """select thread
from ChatThread thread
where thread.userAccount.id = :userId
    and thread.status <> :deletedStatus
order by thread.lastMessageAt desc, thread.id desc"""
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
        thread.lastMessageAt < :beforeLastMessageAt
        or (
            thread.lastMessageAt = :beforeLastMessageAt
            and thread.id < :beforeThreadId
        )
    )
order by thread.lastMessageAt desc, thread.id desc"""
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

    fun countByUserAccountIdAndStatusNot(userId: Long?, status: ChatThreadStatus?): Long
}
