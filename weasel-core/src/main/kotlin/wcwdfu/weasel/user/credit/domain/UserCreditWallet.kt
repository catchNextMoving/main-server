package wcwdfu.weasel.user.credit.domain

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
import jakarta.persistence.Version

import jakarta.persistence.*
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@Entity
@Table(name = "user_credit_wallet")
class UserCreditWallet {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private var id: Long? = null

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, unique = true)
    private var userAccount: UserAccount? = null

    @Column(name = "token_balance", nullable = false)
    var tokenBalance: Long = 0
        protected set

    @Version
    @Column(nullable = false)
    private var version: Long = 0

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(tokenBalance: Long) { this.tokenBalance = tokenBalance }

    fun attachUser(userAccount: UserAccount?) { this.userAccount = userAccount }

    fun addTokens(amount: Long) {
        require(amount > 0) { "Token amount must be positive." }
        this.tokenBalance += amount
    }

    fun subtractTokens(amount: Long) {
        require(amount > 0) { "Token amount must be positive." }
        check(tokenBalance >= amount) { "Insufficient token balance." }
        this.tokenBalance -= amount
    }

    @PrePersist
    fun onCreate() {
        val now = Instant.now()
        this.createdAt = now
        this.updatedAt = now
    }

    @PreUpdate
    fun onUpdate() { this.updatedAt = Instant.now() }

    companion object {
        private const val DEFAULT_TOKEN_BALANCE = 0L

        fun createDefault(): UserCreditWallet { return UserCreditWallet(DEFAULT_TOKEN_BALANCE) }
    }
}
