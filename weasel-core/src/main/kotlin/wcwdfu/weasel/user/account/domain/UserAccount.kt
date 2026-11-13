package wcwdfu.weasel.user.account.domain

import jakarta.persistence.CascadeType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.OneToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table

import jakarta.persistence.*
import wcwdfu.weasel.user.credit.domain.UserCreditWallet
import java.time.Instant

@Entity
@Table(name = "user_account")
class UserAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @Column(name = "google_sub", nullable = false, unique = true, length = 128)
    var googleSub: String? = null
        protected set

    @Column(nullable = false, unique = true, length = 320)
    var email: String? = null
        protected set

    @Column(name = "email_verified", nullable = false)
    var emailVerified: Boolean = false
        protected set

    @Column(nullable = false, length = 15)
    private var nickname: String? = null

    @Column(nullable = false, length = 120)
    var name: String? = null
        protected set

    @Column(name = "contact_phone_e164", length = 16)
    var contactPhoneE164: String? = null
        protected set

    @Column(name = "nickname_changed_at")
    var nicknameChangedAt: Instant? = null
        protected set

    @Column(name = "picture_url", length = 500)
    var pictureUrl: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: UserStatus? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var role: UserRole? = null
        protected set

    @Column(name = "last_login_at", nullable = false)
    var lastLoginAt: Instant? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    var createdAt: Instant? = null
        protected set

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant? = null
        protected set

    @OneToOne(mappedBy = "userAccount", cascade = [CascadeType.ALL], orphanRemoval = true)
    var creditWallet: UserCreditWallet? = null
        protected set

    protected constructor()

    constructor(
        googleSub: String?,
        email: String?,
        emailVerified: Boolean,
        nickname: String?,
        name: String?,
        pictureUrl: String?,
        lastLoginAt: Instant?
    ) {
        this.googleSub = googleSub
        this.email = email
        this.emailVerified = emailVerified
        this.nickname = NicknamePolicy.normalizeAndValidate(nickname)
        this.name = name
        this.pictureUrl = pictureUrl
        this.status = UserStatus.ACTIVE
        this.role = UserRole.USER
        this.lastLoginAt = lastLoginAt
    }

    fun getNickname(): String { return nickname!! }

    val nicknameChangeAvailableAt: Instant?
        get() = if (nicknameChangedAt == null)
            null
        else
            nicknameChangedAt!!.plusSeconds(NICKNAME_CHANGE_INTERVAL_SECONDS)

    fun attachCreditWallet(creditWallet: UserCreditWallet) {
        this.creditWallet = creditWallet
        creditWallet.attachUser(this)
    }

    fun updateGoogleProfile(
        email: String?,
        emailVerified: Boolean,
        name: String?,
        pictureUrl: String?,
        lastLoginAt: Instant?
    ) {
        this.email = email
        this.emailVerified = emailVerified
        this.name = name
        this.pictureUrl = pictureUrl
        this.lastLoginAt = lastLoginAt
    }

    fun changeNickname(nickname: String?, changedAt: Instant) {
        val normalizedNickname = NicknamePolicy.normalizeAndValidate(nickname)
        if (this.nickname == normalizedNickname) return
        val availableAt = this.nicknameChangeAvailableAt
        if (availableAt != null && changedAt.isBefore(availableAt)) {
            throw NicknameChangeCooldownException(availableAt)
        }
        this.nickname = normalizedNickname
        this.nicknameChangedAt = changedAt
    }

    fun updateContactPhone(contactPhone: InternationalPhoneNumber?) {
        this.contactPhoneE164 = if (contactPhone == null) null else contactPhone.value()
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        this.createdAt = now
        this.updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { this.updatedAt = Instant.now() }

    companion object { private val NICKNAME_CHANGE_INTERVAL_SECONDS = 7L * 24L * 60L * 60L }
}
