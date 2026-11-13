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
@Table(name = "payment_transaction")
class PaymentTransaction {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null
        protected set

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private var userAccount: UserAccount? = null

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "product_id", nullable = false)
    var product: PaymentProduct? = null
        protected set

    @Column(name = "payment_id", nullable = false, unique = true, length = 120)
    var paymentId: String? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "transaction_type", nullable = false, length = 30)
    var transactionType: PaymentTransactionType? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    var status: PaymentTransactionStatus? = null
        protected set

    @Column(nullable = false, length = 40)
    private var provider: String? = null

    @Column(name = "channel_key", nullable = false, length = 120)
    private var channelKey: String? = null

    @Column(name = "order_name", nullable = false, length = 180)
    var orderName: String? = null
        protected set

    @Column(nullable = false)
    var amount: Long = 0
        protected set

    @Column(nullable = false, length = 3)
    var currency: String? = null
        protected set

    @Column(name = "paid_at")
    var paidAt: Instant? = null
        protected set

    @Column(name = "failed_at")
    private var failedAt: Instant? = null

    @Column(name = "canceled_at")
    private var canceledAt: Instant? = null

    @Column(name = "failure_reason", length = 500)
    private var failureReason: String? = null

    @Column(name = "created_at", nullable = false, updatable = false)
    private var createdAt: Instant? = null

    @Column(name = "updated_at", nullable = false)
    private var updatedAt: Instant? = null

    protected constructor()

    @kotlin.jvm.JvmOverloads
    constructor(
        userAccount: UserAccount,
        product: PaymentProduct?,
        paymentId: String?,
        transactionType: PaymentTransactionType?,
        provider: String?,
        channelKey: String?,
        orderName: String?,
        amount: Long = product!!.priceAmount,
        currency: String? = product!!.currency
    ) {
        this.userAccount = userAccount
        this.product = product
        this.paymentId = paymentId
        this.transactionType = transactionType
        this.status = PaymentTransactionStatus.READY
        this.provider = provider
        this.channelKey = channelKey
        this.orderName = orderName
        this.amount = amount
        this.currency = currency
    }

    fun getUserAccount(): UserAccount { return userAccount!! }

    fun belongsTo(userAccount: UserAccount?): Boolean {
        return userAccount != null && this.userAccount!!.id == userAccount.id
    }

    val isPaid: Boolean
        get() = status == PaymentTransactionStatus.PAID

    fun markPaid(paidAt: Instant?) {
        this.status = PaymentTransactionStatus.PAID
        this.paidAt = if (paidAt == null) Instant.now() else paidAt
        this.failureReason = null
    }

    fun markFailed(reason: String?) {
        this.status = PaymentTransactionStatus.FAILED
        this.failedAt = Instant.now()
        this.failureReason = reason
    }

    fun markCanceled(reason: String?) {
        this.status = PaymentTransactionStatus.CANCELED
        this.canceledAt = Instant.now()
        this.failureReason = reason
    }

    fun markRefunded(refundedAt: Instant?) {
        this.status = PaymentTransactionStatus.REFUNDED
        this.canceledAt = if (refundedAt == null) Instant.now() else refundedAt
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
