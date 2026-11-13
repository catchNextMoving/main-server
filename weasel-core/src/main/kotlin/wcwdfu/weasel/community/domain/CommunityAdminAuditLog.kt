package wcwdfu.weasel.community.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.Table

import jakarta.persistence.*
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@Entity
@Table(name = "community_admin_audit_log")
class CommunityAdminAuditLog {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private var id: Long? = null

    @Column(name = "target_type", nullable = false, length = 30)
    private var targetType: String? = null

    @Column(name = "target_id", nullable = false, length = 64)
    private var targetId: String? = null

    @Column(nullable = false, length = 40)
    private var action: String? = null

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "admin_id")
    private var admin: UserAccount? = null

    @Column(name = "before_value", columnDefinition = "text")
    private var beforeValue: String? = null

    @Column(name = "after_value", columnDefinition = "text")
    private var afterValue: String? = null

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    protected constructor()
    constructor(
        targetType: String?,
        targetId: String?,
        action: String?,
        admin: UserAccount?,
        beforeValue: String?,
        afterValue: String?
    ) {
        this.targetType = targetType
        this.targetId = targetId
        this.action = action
        this.admin = admin
        this.beforeValue = beforeValue
        this.afterValue = afterValue
    }

    @PrePersist
    fun onCreate() { createdAt = Instant.now() }
}
