package wcwdfu.weasel.chat.infra

import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import wcwdfu.weasel.chat.domain.ChatMessage
import wcwdfu.weasel.chat.domain.ChatMessageRole

interface ChatMessageRepository : JpaRepository<ChatMessage, Long> {
    @Query(
        """select message
from ChatMessage message
where message.thread.id = :threadId
order by message.id desc"""
    )
    fun findMessageFirstPage(
        @Param("threadId") threadId: Long?,
        pageable: Pageable?
    ): MutableList<ChatMessage>

    @Query(
        """select message
from ChatMessage message
where message.thread.id = :threadId
    and message.id < :beforeMessageId
order by message.id desc"""
    )
    fun findMessagePageBefore(
        @Param("threadId") threadId: Long?,
        @Param("beforeMessageId") beforeMessageId: Long?,
        pageable: Pageable?
    ): MutableList<ChatMessage>

    fun countByThreadIdAndRole(threadId: Long?, role: ChatMessageRole?): Long

    fun countByThreadIdAndRoleAndIdLessThan(threadId: Long?, role: ChatMessageRole?, id: Long?): Long

    fun countByThreadIdAndRoleAndIdLessThanEqual(threadId: Long?, role: ChatMessageRole?, id: Long?): Long
}
