package wcwdfu.weasel.community.infra

import java.util.Optional

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import wcwdfu.weasel.community.domain.CommunityCommentReaction
import java.util.*

interface CommunityCommentReactionRepository : JpaRepository<CommunityCommentReaction, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findForUpdateByCommentIdAndUserId(commentId: Long?, userId: Long?): Optional<CommunityCommentReaction>

    fun findAllByCommentIdInAndUserId(
        commentIds: MutableCollection<Long>?,
        userId: Long?
    ): MutableList<CommunityCommentReaction>
}
