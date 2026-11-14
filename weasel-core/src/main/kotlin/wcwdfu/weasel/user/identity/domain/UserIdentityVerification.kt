package wcwdfu.weasel.user.identity.domain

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
import jakarta.persistence.UniqueConstraint

import jakarta.persistence.*
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@Entity
@Table(
    name = "user_identity_verification",
    uniqueConstraints = [UniqueConstraint(
        name = "uk_user_identity_verification_provider_ref",
        columnNames = ["provider", "provider_ref"]
    )]
)
class UserIdentityVerification {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private var userAccount: UserAccount? = null

    @Column(name = "jurisdiction_code", nullable = false, length = 20)
    private var jurisdictionCode: String? = null

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_type", nullable = false, length = 30)
    private var verificationType: IdentityVerificationType? = null

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: IdentityVerificationStatus? = null
        protected set

    @Column(nullable = false, length = 40)
    private var provider: String? = null

    @Column(name = "provider_ref", nullable = false, length = 120)
    var providerRef: String? = null
        protected set

    @Column(name = "verified_at")
    private var verifiedAt: Instant? = null

    @Column(name = "expires_at")
    private var expiresAt: Instant? = null

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(
        userAccount: UserAccount,
        jurisdictionCode: String?,
        verificationType: IdentityVerificationType?,
        status: IdentityVerificationStatus?,
        provider: String?,
        providerRef: String?,
        verifiedAt: Instant?,
        expiresAt: Instant?
    ) {
        this.userAccount = userAccount
        this.jurisdictionCode = jurisdictionCode
        this.verificationType = verificationType
        this.status = status
        this.provider = provider
        this.providerRef = providerRef
        this.verifiedAt = verifiedAt
        this.expiresAt = expiresAt
    }

    fun getUserAccount(): UserAccount { return userAccount!! }

    fun belongsTo(userAccount: UserAccount?): Boolean {
        return userAccount != null && this.userAccount!!.id == userAccount.id
    }

    fun isExpired(now: Instant): Boolean { return expiresAt != null && expiresAt!!.isBefore(now) }

    fun markVerified(verifiedAt: Instant?) {
        this.status = IdentityVerificationStatus.VERIFIED
        this.verifiedAt = verifiedAt
    }

    fun markFailed() { this.status = IdentityVerificationStatus.FAILED }

    fun markExpired() { this.status = IdentityVerificationStatus.EXPIRED }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        this.createdAt = now
        this.updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { this.updatedAt = Instant.now() }
}
