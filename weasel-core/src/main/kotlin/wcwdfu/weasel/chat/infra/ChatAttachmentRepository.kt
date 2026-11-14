package wcwdfu.weasel.chat.infra

import java.util.Optional

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.chat.domain.ChatAttachment
import java.util.*

interface ChatAttachmentRepository : JpaRepository<ChatAttachment, Long> {
    fun findByMessageIdInOrderByIdAsc(messageIds: MutableCollection<Long>?): MutableList<ChatAttachment>

    fun findByMessageThreadIdOrderByIdAsc(threadId: Long?): MutableList<ChatAttachment>

    fun findByIdAndMessageThreadUserAccountId(id: Long?, userId: Long?): Optional<ChatAttachment>
}
