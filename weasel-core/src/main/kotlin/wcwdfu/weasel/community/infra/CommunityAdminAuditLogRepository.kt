package wcwdfu.weasel.community.infra

import org.springframework.data.jpa.repository.JpaRepository
import wcwdfu.weasel.community.domain.CommunityAdminAuditLog

interface CommunityAdminAuditLogRepository : JpaRepository<CommunityAdminAuditLog, Long>
