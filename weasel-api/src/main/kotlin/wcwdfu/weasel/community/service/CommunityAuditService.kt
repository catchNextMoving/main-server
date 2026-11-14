package wcwdfu.weasel.community.service

import org.springframework.stereotype.Service
import wcwdfu.weasel.community.domain.CommunityAdminAuditLog
import wcwdfu.weasel.community.infra.CommunityAdminAuditLogRepository

@Service
class CommunityAuditService(private val repository: CommunityAdminAuditLogRepository) {
    fun record(
        actor: CommunityActor,
        targetType: String?,
        targetId: Any?,
        action: String?,
        beforeValue: String?,
        afterValue: String?
    ) {
        if (!actor.isAdmin) return
        repository.save<CommunityAdminAuditLog>(
            CommunityAdminAuditLog(
                targetType, targetId.toString(), action, actor.user, beforeValue, afterValue
            )
        )
    }
}
