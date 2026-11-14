package wcwdfu.weasel.user.credit.lot.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.OneToOne
import jakarta.persistence.PrePersist
import jakarta.persistence.PreUpdate
import jakarta.persistence.Table

import jakarta.persistence.*
import wcwdfu.weasel.payment.domain.PaymentTransaction
import wcwdfu.weasel.user.account.domain.UserAccount
import java.time.Instant

@Entity
@Table(name = "user_credit_lot")
class UserCreditLot {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private var id: Long? = null

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private var userAccount: UserAccount? = null

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "payment_transaction_id", nullable = false, unique = true)
    private var paymentTransaction: PaymentTransaction? = null

    @Column(name = "original_amount", nullable = false)
    var originalAmount: Long = 0
        protected set

    @Column(name = "remaining_amount", nullable = false)
    var remainingAmount: Long = 0
        protected set

    @Column(name = "expires_at", nullable = false)
    var expiresAt: Instant? = null
        protected set

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    constructor(
        userAccount: UserAccount?,
        paymentTransaction: PaymentTransaction?,
        originalAmount: Long,
        expiresAt: Instant?
    ) {
        require(originalAmount > 0) { "Credit lot amount must be positive." }
        this.userAccount = userAccount
        this.paymentTransaction = paymentTransaction
        this.originalAmount = originalAmount
        this.remainingAmount = originalAmount
        this.expiresAt = expiresAt
    }

    val isUnused: Boolean
        get() = originalAmount == remainingAmount

    fun markRefunded() {
        check(this.isUnused) { "Only unused credit lot can be refunded." }
        this.remainingAmount = 0L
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
