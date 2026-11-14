package wcwdfu.weasel.community.infra

import java.util.Optional

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import wcwdfu.weasel.community.domain.CommunityPostReaction
import java.util.*

interface CommunityPostReactionRepository : JpaRepository<CommunityPostReaction, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    fun findForUpdateByPostIdAndUserId(postId: Long?, userId: Long?): Optional<CommunityPostReaction>

    fun findAllByPostIdInAndUserId(
        postIds: MutableCollection<Long>?,
        userId: Long?
    ): MutableList<CommunityPostReaction>
}
