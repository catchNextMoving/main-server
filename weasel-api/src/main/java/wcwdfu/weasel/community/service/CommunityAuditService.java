package wcwdfu.weasel.community.service;

import org.springframework.stereotype.Service;
import wcwdfu.weasel.community.domain.CommunityAdminAuditLog;
import wcwdfu.weasel.community.infra.CommunityAdminAuditLogRepository;

@Service
public class CommunityAuditService {
    private final CommunityAdminAuditLogRepository repository;

    public CommunityAuditService(CommunityAdminAuditLogRepository repository) {
        this.repository = repository;
    }

    public void record(
        CommunityActor actor,
        String targetType,
        Object targetId,
        String action,
        String beforeValue,
        String afterValue
    ) {
        if (!actor.isAdmin()) return;
        repository.save(new CommunityAdminAuditLog(
            targetType, String.valueOf(targetId), action, actor.user(), beforeValue, afterValue
        ));
    }
}
