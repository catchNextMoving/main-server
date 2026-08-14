package wcwdfu.weasel.community.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import wcwdfu.weasel.user.account.domain.UserAccount;

@Entity
@Table(name = "community_admin_audit_log")
public class CommunityAdminAuditLog {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @Column(name = "target_type", nullable = false, length = 30) private String targetType;
    @Column(name = "target_id", nullable = false, length = 64) private String targetId;
    @Column(nullable = false, length = 40) private String action;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "admin_id") private UserAccount admin;
    @Column(name = "before_value", columnDefinition = "text") private String beforeValue;
    @Column(name = "after_value", columnDefinition = "text") private String afterValue;
    @Column(name = "created_at", nullable = false, updatable = false) private Instant createdAt;

    protected CommunityAdminAuditLog() {}
    public CommunityAdminAuditLog(
        String targetType, String targetId, String action, UserAccount admin, String beforeValue, String afterValue
    ) {
        this.targetType = targetType; this.targetId = targetId; this.action = action;
        this.admin = admin; this.beforeValue = beforeValue; this.afterValue = afterValue;
    }
    @PrePersist void onCreate() { createdAt = Instant.now(); }
}
