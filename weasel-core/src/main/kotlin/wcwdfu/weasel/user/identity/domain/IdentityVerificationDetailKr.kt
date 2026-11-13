package wcwdfu.weasel.user.identity.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.OneToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table

import jakarta.persistence.*
import java.time.Instant

@Entity
@Table(name = "identity_verification_detail_kr")
class IdentityVerificationDetailKr {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private var id: Long? = null

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "verification_id", nullable = false, unique = true)
    var verification: UserIdentityVerification? = null
        protected set

    @Column(name = "phone_e164", nullable = false, length = 20)
    private var phoneE164: String? = null

    @Column(name = "phone_hash", nullable = false, length = 128)
    private var phoneHash: String? = null

    @Column(name = "ci_hash", nullable = false, unique = true, length = 128)
    var ciHash: String? = null
        protected set

    @Column(name = "di_hash", length = 128)
    private var diHash: String? = null

    @Column(length = 40)
    private var carrier: String? = null

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(
        verification: UserIdentityVerification?,
        phoneE164: String?,
        phoneHash: String?,
        ciHash: String?,
        diHash: String?,
        carrier: String?
    ) {
        this.verification = verification
        this.phoneE164 = phoneE164
        this.phoneHash = phoneHash
        this.ciHash = ciHash
        this.diHash = diHash
        this.carrier = carrier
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
