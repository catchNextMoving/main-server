package wcwdfu.weasel.payment.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table

import jakarta.persistence.*
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@Entity
@Table(name = "billing_key")
class BillingKey {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private var userAccount: UserAccount? = null

    @Column(name = "billing_key", nullable = false, unique = true, length = 200)
    var billingKey: String? = null
        protected set

    @Column(nullable = false, length = 40)
    private var provider: String? = null

    @Column(name = "channel_key", nullable = false, length = 120)
    private var channelKey: String? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var status: BillingKeyStatus? = null
        protected set

    @Column(name = "issued_at", nullable = false)
    private var issuedAt: Instant? = null

    @Column(name = "revoked_at")
    private var revokedAt: Instant? = null

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(userAccount: UserAccount, billingKey: String?, provider: String?, channelKey: String?) {
        this.userAccount = userAccount
        this.billingKey = billingKey
        this.provider = provider
        this.channelKey = channelKey
        this.status = BillingKeyStatus.ACTIVE
        this.issuedAt = Instant.now()
    }

    fun getUserAccount(): UserAccount { return userAccount!! }

    val active: Boolean
        get() = status == BillingKeyStatus.ACTIVE

    fun belongsTo(userAccount: UserAccount?): Boolean {
        return userAccount != null && this.userAccount!!.id == userAccount.id
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        this.createdAt = now
        this.updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { this.updatedAt = Instant.now() }
}
